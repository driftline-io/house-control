import SwiftUI
import HouseCore

// MARK: - Bento Card

struct WcCard<Content: View>: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.ambientOptics) private var optics
    @Environment(\.houseMotionLevel) private var motionLevel

    let padding: CGFloat
    let cornerRadius: CGFloat
    let activeTint: Color?
    let content: () -> Content

    init(
        padding: CGFloat = 18,
        cornerRadius: CGFloat = 24,
        activeTint: Color? = nil,
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.padding = padding
        self.cornerRadius = cornerRadius
        self.activeTint = activeTint
        self.content = content
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        VStack(alignment: .leading, spacing: 0) {
            content()
        }
        .padding(padding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            ZStack {
                shape.fill(t.surface)
                if let activeTint {
                    shape.fill(activeTint.opacity(t.isDark ? 0.10 : 0.06))
                }
            }
        )
        .overlay(
            ZStack {
                shape.strokeBorder(
                    activeTint?.opacity(t.isDark ? 0.34 : 0.28) ?? t.border,
                    lineWidth: 1
                )
                if optics.alpha > 0.005 {
                    let rad = optics.lightAngleDeg * .pi / 180.0
                    let dx = cos(rad) * 0.5
                    let dy = sin(rad) * 0.5
                    let rim = Color(hex: optics.tintRgbHex).opacity(optics.alpha)
                    shape.strokeBorder(
                        LinearGradient(
                            colors: [rim, .clear, rim.opacity(0.25)],
                            startPoint: UnitPoint(x: 0.5 + dx, y: 0.5 + dy),
                            endPoint: UnitPoint(x: 0.5 - dx, y: 0.5 - dy)
                        ),
                        lineWidth: 1.25
                    )
                    .animation(motionLevel == .still ? nil : HouseMotion.springSettle, value: optics.lightAngleDeg)
                }
            }
        )
        .shadow(
            color: t.isDark ? Color.clear : Color.black.opacity(0.045),
            radius: 12,
            x: 0,
            y: 4
        )
    }
}

// MARK: - Section Header

struct WcSectionHeader<Trailing: View>: View {
    @Environment(\.wcTokens) private var t
    let title: String
    let subtitle: String?
    let trailing: () -> Trailing

    init(
        _ title: String,
        subtitle: String? = nil,
        @ViewBuilder trailing: @escaping () -> Trailing = { EmptyView() }
    ) {
        self.title = title
        self.subtitle = subtitle
        self.trailing = trailing
    }

    var body: some View {
        HStack(alignment: .center, spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title.uppercased())
                    .font(WcFont.label)
                    .tracking(1.1)
                    .foregroundStyle(t.inkMuted)
                    .lineLimit(2)
                if let subtitle, !subtitle.isEmpty {
                    Text(subtitle)
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkDim)
                        .lineLimit(2)
                }
            }
            Spacer(minLength: 8)
            trailing()
                .fixedSize(horizontal: true, vertical: false)
        }
    }
}

// MARK: - Pill Chip

struct WcChip: View {
    @Environment(\.wcTokens) private var t

    let title: String
    let symbol: String?
    let active: Bool
    let activeColor: Color?
    let action: () -> Void

    init(
        _ title: String,
        symbol: String? = nil,
        active: Bool = false,
        activeColor: Color? = nil,
        action: @escaping () -> Void
    ) {
        self.title = title
        self.symbol = symbol
        self.active = active
        self.activeColor = activeColor
        self.action = action
    }

    var body: some View {
        let tint = activeColor ?? t.accent
        Button {
            Haptics.selection()
            action()
        } label: {
            HStack(spacing: 6) {
                if let symbol {
                    Image(systemName: symbol)
                        .font(.system(size: 13, weight: .semibold))
                }
                Text(title)
                    .font(WcFont.bodySmSemi)
                    .lineLimit(1)
            }
            .foregroundStyle(active ? Color.white : t.ink)
            .padding(.horizontal, 14)
            .padding(.vertical, 9)
            .background(
                Capsule().fill(active ? tint : t.sunken)
            )
            .overlay(
                Capsule().strokeBorder(active ? Color.clear : t.border, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Tab Sort Pill

struct TabSortPill: View {
    @Environment(\.wcTokens) private var t
    let mode: TabSortMode
    let onToggle: () -> Void

    var body: some View {
        Button {
            Haptics.selection()
            onToggle()
        } label: {
            HStack(spacing: 6) {
                Image(systemName: mode == .recent ? "clock.arrow.circlepath" : "textformat.abc")
                    .font(.system(size: 12, weight: .semibold))
                Text(mode.label)
                    .font(WcFont.bodySmSemi)
                    .lineLimit(1)
            }
            .foregroundStyle(t.ink)
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(Capsule().fill(t.surface))
            .overlay(Capsule().strokeBorder(t.border, lineWidth: 1))
            .fixedSize(horizontal: true, vertical: false)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Sort order: \(mode.label)")
    }
}

// MARK: - Status Badge

struct StatusBadge: View {
    let text: String
    let color: Color

    var body: some View {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty {
            Text(trimmed)
                .font(WcFont.micro)
                .tracking(0.6)
                .foregroundStyle(color)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
                .padding(.horizontal, 9)
                .padding(.vertical, 4)
                .background(Capsule().fill(color.opacity(0.16)))
        }
    }
}

// MARK: - Empty State Card

struct EmptyStateCard: View {
    @Environment(\.wcTokens) private var t
    let symbol: String
    let title: String
    let message: String
    var actionTitle: String? = nil
    var action: (() -> Void)? = nil

    var body: some View {
        WcCard(padding: 24) {
            VStack(spacing: 12) {
                ZStack {
                    Circle()
                        .fill(t.sunken)
                        .frame(width: 52, height: 52)
                    Image(systemName: symbol)
                        .font(.system(size: 22, weight: .medium))
                        .foregroundStyle(t.inkMuted)
                }
                Text(title)
                    .font(WcFont.title)
                    .foregroundStyle(t.ink)
                    .multilineTextAlignment(.center)
                Text(message)
                    .font(WcFont.bodySm)
                    .foregroundStyle(t.inkMuted)
                    .multilineTextAlignment(.center)
                if let actionTitle, let action {
                    Button {
                        Haptics.light()
                        action()
                    } label: {
                        Text(actionTitle)
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(.white)
                            .lineLimit(1)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 9)
                            .background(Capsule().fill(t.accent))
                    }
                    .buttonStyle(.plain)
                    .padding(.top, 4)
                }
            }
            .frame(maxWidth: .infinity)
        }
    }
}

// MARK: - Cohesive Tactile Pill Brightness Slider

struct BrightnessTouchBar: View {
    @Environment(\.wcTokens) private var t

    let isOn: Bool
    let percent: Int
    let available: Bool
    var tintColor: Color? = nil
    var barHeight: CGFloat = 40
    var cornerRadius: CGFloat = 12
    let onCommit: (Int) -> Void

    @State private var dragFraction: Double?

    private var fillColor: Color {
        guard let tintColor else {
            return t.amber.opacity(t.isDark ? 0.74 : 0.78)
        }
        return Color.blend(t.amber, with: tintColor, amount: 0.28).opacity(t.isDark ? 0.76 : 0.80)
    }

    private var thumbColor: Color {
        Color.white.opacity(0.94)
    }

    var body: some View {
        let fraction = dragFraction ?? (isOn ? Double(min(max(percent, 0), 100)) / 100.0 : 0.0)
        let shownPct = Int((fraction * 100.0).rounded())
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)

        GeometryReader { geo in
            let width = max(geo.size.width, 1)
            let fillW = (isOn || dragFraction != nil) ? max(0, width * fraction) : 0
            ZStack(alignment: .leading) {
                shape.fill(t.sunken)

                if fillW > 1 {
                    let clampedW = min(width, max(fillW, cornerRadius * 0.9))
                    shape
                        .fill(fillColor)
                        .frame(width: clampedW)
                        .animation(dragFraction == nil ? HouseMotion.springSettle : nil, value: fraction)
                        .overlay(alignment: .trailing) {
                            Capsule()
                                .fill(thumbColor)
                                .frame(width: 3.5, height: min(max(barHeight * 0.42, 12), 18))
                                .padding(.trailing, 8)
                        }
                }

                HStack {
                    Spacer()
                    Text((isOn || dragFraction != nil) && shownPct > 0 ? "\(shownPct) %" : "Off")
                        .font(WcFont.bodySmSemi)
                        .monospacedDigit()
                        .foregroundStyle(
                            fraction > 0.80
                                ? (t.isDark ? Color(hex: 0xF4F5F7) : Color(hex: 0x1E222B))
                                : t.inkMuted
                        )
                }
                .padding(.trailing, 12)
            }
            .clipShape(shape)
            .overlay(shape.strokeBorder(t.border, lineWidth: 1))
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        guard available else { return }
                        let f = min(max(value.location.x / width, 0.01), 1.0)
                        dragFraction = f
                    }
                    .onEnded { value in
                        guard available else { return }
                        let f = min(max(value.location.x / width, 0.01), 1.0)
                        let committed = min(max(Int((f * 100.0).rounded()), 1), 100)
                        dragFraction = nil
                        Haptics.light()
                        onCommit(committed)
                    }
            )
        }
        .frame(height: barHeight)
        .opacity(available ? 1.0 : 0.45)
    }
}

extension Color {
    static func blend(_ a: Color, with b: Color, amount: Double) -> Color {
        let t = min(max(amount, 0), 1)
        let ua = UIColor(a)
        let ub = UIColor(b)
        var r1: CGFloat = 0, g1: CGFloat = 0, b1: CGFloat = 0, a1: CGFloat = 0
        var r2: CGFloat = 0, g2: CGFloat = 0, b2: CGFloat = 0, a2: CGFloat = 0
        ua.getRed(&r1, green: &g1, blue: &b1, alpha: &a1)
        ub.getRed(&r2, green: &g2, blue: &b2, alpha: &a2)
        return Color(
            red: Double(r1 + (r2 - r1) * CGFloat(t)),
            green: Double(g1 + (g2 - g1) * CGFloat(t)),
            blue: Double(b1 + (b2 - b1) * CGFloat(t)),
            opacity: Double(a1 + (a2 - a1) * CGFloat(t))
        )
    }
}

// MARK: - 6-Second Undo Toast

struct UndoToastBar: View {
    @Environment(\.wcTokens) private var t
    let label: String
    let onUndo: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "arrow.uturn.backward.circle.fill")
                .font(.system(size: 20))
                .foregroundStyle(t.amber)
            Text(label)
                .font(WcFont.bodySmSemi)
                .foregroundStyle(t.dockInk)
                .lineLimit(1)
            Spacer(minLength: 4)
            Button {
                Haptics.medium()
                onUndo()
            } label: {
                Text("Undo")
                    .font(WcFont.bodySmSemi)
                    .foregroundStyle(Color(hex: 0x111315))
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 6)
                    .background(Capsule().fill(t.amber))
            }
            .buttonStyle(.plain)
            Button {
                onDismiss()
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(t.dockInkMuted)
                    .padding(6)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(
            Capsule().fill(t.dockBg)
        )
        .overlay(
            Capsule().strokeBorder(Color.white.opacity(0.14), lineWidth: 1)
        )
        .shadow(color: Color.black.opacity(0.28), radius: 14, x: 0, y: 6)
        .frame(maxWidth: 440)
    }
}

// MARK: - Wrapping Flow Layout

struct WcFlowLayout: Layout {
    var spacing: CGFloat = 8
    var lineSpacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        let childProposal = ProposedViewSize(width: maxWidth.isFinite ? maxWidth : nil, height: nil)
        var x: CGFloat = 0
        var y: CGFloat = 0
        var rowHeight: CGFloat = 0
        var maxUsedWidth: CGFloat = 0

        for subview in subviews {
            let measured = subview.sizeThatFits(childProposal)
            let w = maxWidth.isFinite ? min(measured.width, maxWidth) : measured.width
            if x > 0 && x + w > maxWidth {
                x = 0
                y += rowHeight + lineSpacing
                rowHeight = 0
            }
            rowHeight = max(rowHeight, measured.height)
            x += w + spacing
            maxUsedWidth = max(maxUsedWidth, min(x - spacing, maxWidth))
        }
        return CGSize(width: maxUsedWidth, height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let maxWidth = bounds.width > 0 ? bounds.width : .infinity
        let childProposal = ProposedViewSize(width: maxWidth.isFinite ? maxWidth : nil, height: nil)
        var x = bounds.minX
        var y = bounds.minY
        var rowHeight: CGFloat = 0

        for subview in subviews {
            let measured = subview.sizeThatFits(childProposal)
            let w = maxWidth.isFinite ? min(measured.width, maxWidth) : measured.width
            if x > bounds.minX && x + w > bounds.maxX {
                x = bounds.minX
                y += rowHeight + lineSpacing
                rowHeight = 0
            }
            subview.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(width: w, height: measured.height))
            rowHeight = max(rowHeight, measured.height)
            x += w + spacing
        }
    }
}

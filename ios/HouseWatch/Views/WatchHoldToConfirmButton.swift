import SwiftUI
import WatchKit

/// Reusable watchOS hold-to-confirm button (850 ms deliberate press) with animated fill/ring
/// and WatchKit tactile haptics, preventing accidental sleeve taps on locks, alarm disarm,
/// garage covers, and EV unlock/frunk/trunk.
struct WatchHoldToConfirmRow: View {
    let title: String
    var subtitle: String = "Hold to confirm"
    let systemImage: String
    var tint: Color = Color(red: 1.0, green: 0.42, blue: 0.42)
    var enabled: Bool = true
    var holdDuration: TimeInterval = 0.85
    let onConfirm: () -> Void

    @State private var isPressing = false
    @State private var progress: CGFloat = 0
    @State private var holdTask: Task<Void, Never>?

    var body: some View {
        ZStack(alignment: .leading) {
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(Color(white: 0.11))

            GeometryReader { geo in
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(tint.opacity(0.35))
                    .frame(width: geo.size.width * progress)
            }
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

            HStack(spacing: 9) {
                Image(systemName: systemImage)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(enabled ? tint : .secondary)
                    .frame(width: 24, height: 24)
                    .background(Circle().fill(tint.opacity(enabled ? 0.18 : 0.08)))

                VStack(alignment: .leading, spacing: 1) {
                    Text(title)
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(enabled ? .white : .secondary)
                        .lineLimit(1)
                    Text(isPressing ? "Keep holding…" : subtitle)
                        .font(.caption2)
                        .foregroundStyle(isPressing ? tint : .secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
        }
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(isPressing ? tint : tint.opacity(enabled ? 0.45 : 0.18), lineWidth: 1)
        )
        .frame(minHeight: 46)
        .gesture(
            DragGesture(minimumDistance: 0)
                .onChanged { _ in
                    guard enabled, !isPressing else { return }
                    startHold()
                }
                .onEnded { _ in
                    cancelHold()
                }
        )
    }

    private func startHold() {
        isPressing = true
        progress = 0
        WKInterfaceDevice.current().play(.click)
        holdTask?.cancel()
        holdTask = Task { @MainActor in
            let steps = 28
            let stepNs = UInt64((holdDuration / Double(steps)) * 1_000_000_000)
            for i in 1...steps {
                try? await Task.sleep(nanoseconds: stepNs)
                guard !Task.isCancelled, isPressing else { return }
                withAnimation(.linear(duration: holdDuration / Double(steps))) {
                    progress = CGFloat(i) / CGFloat(steps)
                }
            }
            guard !Task.isCancelled, isPressing else { return }
            isPressing = false
            progress = 0
            WKInterfaceDevice.current().play(.success)
            onConfirm()
        }
    }

    private func cancelHold() {
        holdTask?.cancel()
        holdTask = nil
        isPressing = false
        withAnimation(.easeOut(duration: 0.15)) {
            progress = 0
        }
    }
}

/// Compact circular Hold-to-Confirm button with glowing ring for EV actions (Frunk, Trunk).
struct WatchHoldToConfirmCircle: View {
    let label: String
    let systemImage: String
    var tint: Color = Color(red: 1.0, green: 0.42, blue: 0.42)
    var enabled: Bool = true
    var holdDuration: TimeInterval = 0.85
    let onConfirm: () -> Void

    @State private var isPressing = false
    @State private var progress: CGFloat = 0
    @State private var holdTask: Task<Void, Never>?

    var body: some View {
        VStack(spacing: 3) {
            ZStack {
                Circle()
                    .fill(isPressing ? tint.opacity(0.24) : Color(white: 0.14))
                Circle()
                    .stroke(tint.opacity(0.28), lineWidth: 3)
                Circle()
                    .trim(from: 0, to: progress)
                    .stroke(tint, style: StrokeStyle(lineWidth: 3.5, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                Image(systemName: systemImage)
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(enabled ? tint : .secondary)
            }
            .frame(width: 44, height: 44)
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { _ in
                        guard enabled, !isPressing else { return }
                        startHold()
                    }
                    .onEnded { _ in cancelHold() }
            )

            Text(isPressing ? "Hold…" : label)
                .font(.caption2.weight(.medium))
                .foregroundStyle(isPressing ? tint : .secondary)
                .lineLimit(1)
        }
    }

    private func startHold() {
        isPressing = true
        progress = 0
        WKInterfaceDevice.current().play(.click)
        holdTask?.cancel()
        holdTask = Task { @MainActor in
            let steps = 28
            let stepNs = UInt64((holdDuration / Double(steps)) * 1_000_000_000)
            for i in 1...steps {
                try? await Task.sleep(nanoseconds: stepNs)
                guard !Task.isCancelled, isPressing else { return }
                withAnimation(.linear(duration: holdDuration / Double(steps))) {
                    progress = CGFloat(i) / CGFloat(steps)
                }
            }
            guard !Task.isCancelled, isPressing else { return }
            isPressing = false
            progress = 0
            WKInterfaceDevice.current().play(.success)
            onConfirm()
        }
    }

    private func cancelHold() {
        holdTask?.cancel()
        holdTask = nil
        isPressing = false
        withAnimation(.easeOut(duration: 0.15)) {
            progress = 0
        }
    }
}

import SwiftUI
import HouseCore

// MARK: - Weighted Rotary Dial View (Native SwiftUI parity with TactileAtelierUi.kt)

struct WeightedRotaryDialView: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.houseMotionLevel) private var motionLevel

    let value: Double
    let min: Double
    let max: Double
    let step: Double
    let color: Color
    let label: String
    let now: Double?
    var small: Bool = false
    let formatValue: (Double) -> String
    let onSet: (Double) -> Void

    @State private var liveDragVal: Double?
    @State private var lastDragAngleDeg: Double?
    @State private var lastDragTimestamp: TimeInterval = 0
    @State private var angularVelocityDegPerSec: Double = 0
    @State private var rubberBandDeg: Double = 0

    private var isStill: Bool { motionLevel == .still }
    private var lo: Double { Swift.min(min, max) }
    private var hi: Double { Swift.max(min, max) }
    private var span: Double { hi - lo }
    private var safeStep: Double { (step.isFinite && step > 0) ? step : 0.5 }
    private var displayVal: Double { Swift.min(Swift.max(liveDragVal ?? value, lo), hi) }
    private var targetFrac: Double { span > 1e-6 ? Swift.min(Swift.max((displayVal - lo) / span, 0), 1) : 0 }

    var body: some View {
        let size: CGFloat = small ? 220 : 272
        let strokeW: CGFloat = small ? 13 : 18
        VStack(spacing: 12) {
            ZStack {
                Circle()
                    .trim(from: 0, to: 0.75)
                    .stroke(t.sunken, style: StrokeStyle(lineWidth: strokeW, lineCap: .round))
                    .rotationEffect(.degrees(135 + rubberBandDeg))
                Circle()
                    .trim(from: 0, to: 0.75 * targetFrac)
                    .stroke(color, style: StrokeStyle(lineWidth: strokeW, lineCap: .round))
                    .rotationEffect(.degrees(135 + rubberBandDeg))
                    .animation(isStill || liveDragVal != nil ? nil : HouseMotion.springSettle, value: targetFrac)
                Circle()
                    .fill(t.surface)
                    .padding(small ? 30 : 38)
                VStack(spacing: 2) {
                    Text(liveDragVal != nil ? "SET TO" : label)
                        .font(WcFont.label)
                        .foregroundStyle(color)
                    Text(formatValue(displayVal))
                        .font(.system(size: small ? 44 : 54, weight: .semibold, design: .rounded))
                        .foregroundStyle(t.ink)
                        .monospacedDigit()
                    if let now {
                        Text("Now \(formatValue(now))")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }
                }
            }
            .frame(width: size, height: size)
            .contentShape(Circle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { gesture in
                        let dx = Double(gesture.location.x - size / 2)
                        let dy = Double(gesture.location.y - size / 2)
                        let angle = (atan2(dy, dx) * 180.0 / .pi + 360.0).truncatingRemainder(dividingBy: 360.0)
                        let nowTs = ProcessInfo.processInfo.systemUptime
                        if let prevA = lastDragAngleDeg, lastDragTimestamp > 0 {
                            let dt = Swift.max(nowTs - lastDragTimestamp, 0.008)
                            var da = angle - prevA
                            if da > 180 { da -= 360 }
                            if da < -180 { da += 360 }
                            angularVelocityDegPerSec = da / dt
                        }
                        lastDragAngleDeg = angle
                        lastDragTimestamp = nowTs
                        if let next = RotaryDialPhysics.angleDegToValue(dx: dx, dy: dy, min: lo, max: hi, step: safeStep) {
                            let prev = liveDragVal ?? value
                            if RotaryDialPhysics.crossedDetent(prevVal: prev, nextVal: next, step: safeStep) {
                                Haptics.selection()
                            }
                            if !isStill && (next <= lo && angularVelocityDegPerSec < 0 || next >= hi && angularVelocityDegPerSec > 0) {
                                rubberBandDeg = RotaryDialPhysics.rubberBandOvershootDeg(angularVelocityDegPerSec * 0.03)
                            } else {
                                rubberBandDeg = 0
                            }
                            liveDragVal = next
                        }
                    }
                    .onEnded { _ in
                        let cur = liveDragVal ?? value
                        let committed = isStill ? cur : RotaryDialPhysics.computeFlingTarget(
                            currentVal: cur,
                            angularVelocityDegPerSec: angularVelocityDegPerSec,
                            min: lo,
                            max: hi,
                            step: safeStep
                        )
                        liveDragVal = nil
                        lastDragAngleDeg = nil
                        lastDragTimestamp = 0
                        angularVelocityDegPerSec = 0
                        withAnimation(isStill ? nil : HouseMotion.springSettle) { rubberBandDeg = 0 }
                        onSet(committed)
                    }
            )

            HStack(spacing: 56) {
                Button {
                    Haptics.selection()
                    onSet(Swift.max(value - safeStep, lo))
                } label: {
                    Image(systemName: "minus")
                        .font(.system(size: 16, weight: .semibold))
                        .frame(width: 44, height: 44)
                        .background(Circle().fill(t.surface))
                        .overlay(Circle().strokeBorder(t.border, lineWidth: 1))
                }
                .buttonStyle(.plain)
                Button {
                    Haptics.selection()
                    onSet(Swift.min(value + safeStep, hi))
                } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 16, weight: .semibold))
                        .frame(width: 44, height: 44)
                        .background(Circle().fill(t.surface))
                        .overlay(Circle().strokeBorder(t.border, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }
        }
    }
}

// MARK: - Direct Pull Slatted Blind View

struct DirectPullSlattedBlindView: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.houseMotionLevel) private var motionLevel

    let reportedPct: Int
    let isAvailable: Bool
    let onCommitPosition: (Int) -> Void

    @State private var dragPct: Int?
    @State private var dragStartPct: Int = 0
    @State private var slatTiltDeg: Double = 0
    @State private var lastDragTs: TimeInterval = 0
    @State private var lastDragY: CGFloat = 0

    private var isStill: Bool { motionLevel == .still }
    private var effectivePct: Int { Swift.min(Swift.max(dragPct ?? reportedPct, 0), 100) }
    private var openFrac: Double { Double(effectivePct) / 100.0 }

    var body: some View {
        GeometryReader { geo in
            let height = Swift.max(geo.size.height, 80)
            let dropBottom = 12 + (height - 12) * (1.0 - openFrac)
            ZStack(alignment: .top) {
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .fill(LinearGradient(
                        colors: t.isDark ? [Color(hex: 0x1A2535), Color(hex: 0x111822)] : [Color(hex: 0xDCEBF9), Color(hex: 0xEDF4FA)],
                        startPoint: .top,
                        endPoint: .bottom
                    ))
                VStack(spacing: 6) {
                    ForEach(0..<10, id: \.self) { idx in
                        let yPos = 16.0 + Double(idx) * 13.0
                        if yPos + 7 <= dropBottom {
                            RoundedRectangle(cornerRadius: 3, style: .continuous)
                                .fill(t.isDark ? Color(hex: 0x475569) : Color(hex: 0xE9E2D7))
                                .frame(height: 7)
                                .rotation3DEffect(.degrees(isStill ? 0 : slatTiltDeg), axis: (x: 1, y: 0, z: 0))
                        }
                    }
                    Spacer(minLength: 0)
                }
                .padding(.top, 16)
                .padding(.horizontal, 8)
                RoundedRectangle(cornerRadius: 3, style: .continuous)
                    .fill(t.accent)
                    .frame(height: 6)
                    .padding(.horizontal, 8)
                    .offset(y: Swift.max(dropBottom - 6, 12))
                Text(dragPct != nil ? "Release: \(effectivePct)% open" : "Drag blind · \(effectivePct)% open")
                    .font(WcFont.micro.weight(.semibold))
                    .foregroundStyle(t.ink)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 3)
                    .background(Capsule().fill(t.surface.opacity(0.88)))
                    .overlay(Capsule().strokeBorder(t.border, lineWidth: 1))
                    .frame(maxHeight: .infinity, alignment: .bottom)
                    .padding(.bottom, 8)
            }
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.border, lineWidth: 1))
            .gesture(
                DragGesture()
                    .onChanged { gesture in
                        guard isAvailable else { return }
                        if dragPct == nil { dragStartPct = effectivePct }
                        let nowTs = ProcessInfo.processInfo.systemUptime
                        if lastDragTs > 0 {
                            let dt = Swift.max(nowTs - lastDragTs, 0.008)
                            let vy = Double(gesture.translation.height - lastDragY) / dt
                            slatTiltDeg = isStill ? 0 : DirectBlindPullPhysics.slatTiltAngleDeg(dragVelocityYPxPerSec: vy, openFrac: openFrac)
                        }
                        lastDragTs = nowTs
                        lastDragY = gesture.translation.height
                        let next = DirectBlindPullPhysics.verticalDragToPositionPct(startPct: dragStartPct, deltaYPx: Double(gesture.translation.height), trackHeightPx: Double(height))
                        if (dragPct ?? dragStartPct) / 10 != next / 10 { Haptics.selection() }
                        dragPct = next
                    }
                    .onEnded { _ in
                        let commit = dragPct
                        dragPct = nil
                        lastDragTs = 0
                        lastDragY = 0
                        withAnimation(isStill ? nil : HouseMotion.springSettle) { slatTiltDeg = 0 }
                        if let commit { onCommitPosition(commit) }
                    }
            )
        }
        .frame(height: 148)
    }
}

// MARK: - Magnetic Deadbolt Throw View

struct MagneticDeadboltThrowView: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.houseMotionLevel) private var motionLevel

    let name: String
    let isLocked: Bool
    let isAvailable: Bool
    let onToggleLock: () -> Void

    @State private var dragPx: CGFloat = 0
    @State private var committedInDrag: Bool = false
    @State private var prevResisted: Double = 0

    private var isStill: Bool { motionLevel == .still }
    private var tint: Color { !isAvailable ? t.alert : (isLocked ? t.battery : Color(hex: 0xF59E0B)) }

    var body: some View {
        GeometryReader { geo in
            let thumbSize: CGFloat = 34
            let maxTravel = Swift.max(geo.size.width - thumbSize - 8, 1)
            let rawProg = DeadboltThrowPhysics.throwProgress(dragPx: Double(dragPx), trackWidthPx: Double(maxTravel), currentlyLocked: isLocked)
            let resisted = DeadboltThrowPhysics.applyMagneticResistance(rawProg)
            let baseFrac: Double = isLocked ? 0 : 1
            let frac = dragPx != 0 ? (isLocked ? resisted : 1.0 - resisted) : baseFrac

            ZStack(alignment: .leading) {
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(tint.opacity(0.13))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(tint.opacity(0.35), lineWidth: 1))
                Text(!isAvailable ? "\(name): Offline" : (isLocked ? "Slide → \(name)" : "\(name) · Slide ←"))
                    .font(WcFont.micro.weight(.semibold))
                    .foregroundStyle(t.ink)
                    .lineLimit(1)
                    .frame(maxWidth: .infinity)
                    .padding(.horizontal, 38)
                Circle()
                    .fill(tint)
                    .frame(width: thumbSize, height: thumbSize)
                    .overlay(
                        Image(systemName: isLocked ? "lock.fill" : "lock.open.fill")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(.white)
                    )
                    .offset(x: 4 + CGFloat(frac) * maxTravel)
                    .animation(isStill || dragPx != 0 ? nil : HouseMotion.springSettle, value: frac)
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 2)
                    .onChanged { gesture in
                        guard isAvailable, !committedInDrag else { return }
                        dragPx = gesture.translation.width
                        let nextRaw = DeadboltThrowPhysics.throwProgress(dragPx: Double(dragPx), trackWidthPx: Double(maxTravel), currentlyLocked: isLocked)
                        let nextRes = DeadboltThrowPhysics.applyMagneticResistance(nextRaw)
                        if DeadboltThrowPhysics.crossedMidDetent(prevProgress: prevResisted, nextProgress: nextRes) {
                            Haptics.light()
                        }
                        prevResisted = nextRes
                        if DeadboltThrowPhysics.didCompleteThrow(nextRes) {
                            committedInDrag = true
                            dragPx = 0
                            prevResisted = 0
                            Haptics.medium()
                            onToggleLock()
                        }
                    }
                    .onEnded { _ in
                        dragPx = 0
                        prevResisted = 0
                        committedInDrag = false
                    }
            )
        }
        .frame(width: 224, height: 44)
    }
}

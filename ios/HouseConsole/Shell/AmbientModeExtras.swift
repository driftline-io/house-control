import SwiftUI
import HouseCore

// MARK: - Ambient Photo Frame View

struct AmbientPhotoFrameView: View {
    let image: UIImage?
    let timeText: String
    let dateText: String
    let weatherText: String?
    let isStill: Bool

    var body: some View {
        TimelineView(.animation(minimumInterval: isStill ? 60.0 : 1.0 / 20.0, paused: isStill)) { ctx in
            let t = isStill ? 0.0 : ctx.date.timeIntervalSinceReferenceDate
            let scale = isStill ? 1.0 : (1.03 + 0.03 * sin(t * 0.08))
            let dx = isStill ? 0.0 : 12.0 * sin(t * 0.05)
            let dy = isStill ? 0.0 : 6.0 * cos(t * 0.04)

            ZStack {
                if let uiImg = image {
                    Image(uiImage: uiImg)
                        .resizable()
                        .aspectRatio(contentMode: .fill)
                        .scaleEffect(scale)
                        .offset(x: dx, y: dy)
                        .ignoresSafeArea()
                    LinearGradient(
                        colors: [.black.opacity(0.28), .black.opacity(0.05), .black.opacity(0.62)],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                    .ignoresSafeArea()
                } else {
                    LinearGradient(
                        colors: [Color(hex: 0x0B1320), Color(hex: 0x162238), Color(hex: 0x06090F)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                    .ignoresSafeArea()
                    VStack(spacing: 6) {
                        Image(systemName: "photo.on.rectangle.angled")
                            .font(.system(size: 32))
                            .foregroundStyle(Color.white.opacity(0.32))
                        Text("Add a camera snapshot or Immich album to display photos")
                            .font(WcFont.bodySm)
                            .foregroundStyle(Color.white.opacity(0.45))
                    }
                }

                VStack {
                    Spacer()
                    HStack(alignment: .bottom) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(timeText)
                                .font(.system(size: 54, weight: .light))
                                .monospacedDigit()
                                .foregroundStyle(.white)
                            Text(dateText)
                                .font(WcFont.bodySm)
                                .foregroundStyle(Color.white.opacity(0.75))
                        }
                        Spacer()
                        if let wx = weatherText, !wx.isEmpty {
                            Text(wx)
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(.white.opacity(0.9))
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(Capsule().fill(Color.black.opacity(0.45)))
                        }
                    }
                    .padding(.horizontal, 28)
                    .padding(.bottom, 76)
                }
            }
        }
    }
}

// MARK: - Ambient Weather Mood View

struct AmbientWeatherMoodView: View {
    let condition: String
    let tempText: String?
    let timeText: String
    let dateText: String
    let isNight: Bool
    let isStill: Bool

    var body: some View {
        let low = condition.lowercased()
        let isRain = low.contains("rain") || low.contains("pour") || low.contains("lightning")
        let isSnow = low.contains("snow") || low.contains("hail")
        let isCloudy = low.contains("cloud") || low.contains("fog") || low.contains("overcast")

        TimelineView(.animation(minimumInterval: isStill ? 60.0 : 1.0 / 24.0, paused: isStill)) { ctx in
            let t = isStill ? 0.0 : ctx.date.timeIntervalSinceReferenceDate
            ZStack {
                LinearGradient(
                    colors: backgroundColors(isRain: isRain, isSnow: isSnow, isCloudy: isCloudy),
                    startPoint: .top,
                    endPoint: .bottom
                )
                .ignoresSafeArea()

                Canvas { graphics, size in
                    if !isNight && !isRain && !isCloudy {
                        let sunCenter = CGPoint(x: size.width * 0.72, y: size.height * 0.24)
                        graphics.fill(
                            Path(ellipseIn: CGRect(x: sunCenter.x - 140, y: sunCenter.y - 140, width: 280, height: 280)),
                            with: .radialGradient(
                                Gradient(colors: [Color(hex: 0xFCD34D).opacity(0.32), .clear]),
                                center: sunCenter,
                                startRadius: 10,
                                endRadius: 140
                            )
                        )
                    }
                    if isCloudy || isRain || isSnow {
                        for i in 0..<5 {
                            let baseX = (Double(i) * 0.24 + (isStill ? 0.0 : (t * 0.008 * Double(i % 2 == 0 ? 1 : -1)))).truncatingRemainder(dividingBy: 1.2)
                            let cx = (baseX < 0 ? baseX + 1.2 : baseX) * size.width
                            let cy = size.height * (0.14 + Double(i % 3) * 0.09)
                            let w = size.width * 0.34
                            let h = 68.0
                            graphics.fill(
                                Path(ellipseIn: CGRect(x: cx - w / 2, y: cy - h / 2, width: w, height: h)),
                                with: .color(Color.white.opacity(isNight ? 0.06 : 0.14))
                            )
                        }
                    }
                    if isRain {
                        for i in 0..<36 {
                            let seed = Double(i) * 37.3
                            let x = (seed.truncatingRemainder(dividingBy: 1.0) + (isStill ? 0.0 : 0.04 * sin(t))).truncatingRemainder(dividingBy: 1.0) * size.width
                            let yNorm = ((seed * 1.7) + (isStill ? 0.0 : t * 0.75)).truncatingRemainder(dividingBy: 1.0)
                            let y = yNorm * size.height
                            var drop = Path()
                            drop.move(to: CGPoint(x: x, y: y))
                            drop.addLine(to: CGPoint(x: x - 4, y: y + 18))
                            graphics.stroke(drop, with: .color(Color(hex: 0x93C5FD).opacity(0.32)), lineWidth: 1.1)
                        }
                    } else if isSnow {
                        for i in 0..<28 {
                            let seed = Double(i) * 19.7
                            let x = ((seed * 0.37).truncatingRemainder(dividingBy: 1.0) + (isStill ? 0.0 : 0.02 * sin(t + Double(i)))) * size.width
                            let y = ((seed * 0.73) + (isStill ? 0.0 : t * 0.08)).truncatingRemainder(dividingBy: 1.0) * size.height
                            graphics.fill(Path(ellipseIn: CGRect(x: x, y: y, width: 3.5, height: 3.5)), with: .color(.white.opacity(0.45)))
                        }
                    }
                }
                .ignoresSafeArea()

                VStack(spacing: 10) {
                    Text(timeText)
                        .font(.system(size: 72, weight: .light))
                        .monospacedDigit()
                        .foregroundStyle(.white)
                    Text(dateText)
                        .font(WcFont.bodySm)
                        .foregroundStyle(Color.white.opacity(0.75))
                    HStack(spacing: 10) {
                        if let temp = tempText {
                            Text(temp)
                                .font(.system(size: 28, weight: .medium))
                                .foregroundStyle(.white)
                        }
                        Text(condition.replacingOccurrences(of: "-", with: " ").capitalized)
                            .font(WcFont.body)
                            .foregroundStyle(Color.white.opacity(0.8))
                    }
                    .padding(.top, 8)
                }
            }
        }
    }

    private func backgroundColors(isRain: Bool, isSnow: Bool, isCloudy: Bool) -> [Color] {
        if isNight {
            return [Color(hex: 0x050914), Color(hex: 0x0F172A), Color(hex: 0x1E293B)]
        }
        if isRain {
            return [Color(hex: 0x1E293B), Color(hex: 0x334155), Color(hex: 0x0F172A)]
        }
        if isSnow {
            return [Color(hex: 0x334155), Color(hex: 0x475569), Color(hex: 0x1E293B)]
        }
        if isCloudy {
            return [Color(hex: 0x1E3A5F), Color(hex: 0x334155), Color(hex: 0x0F172A)]
        }
        return [Color(hex: 0x1D4ED8), Color(hex: 0x3B82F6), Color(hex: 0x0F172A)]
    }
}

// MARK: - Ambient Full-Screen Now Playing View

struct AmbientNowPlayingFullView: View {
    let title: String
    let artist: String
    let isPlaying: Bool
    let onPrev: () -> Void
    let onPlayPause: () -> Void
    let onNext: () -> Void

    var body: some View {
        ZStack {
            // Calm warm-neutral low-luma glow (#F0C694) matching Android lowLumaConfidenceGlow
            RadialGradient(
                colors: [Color(hex: 0xF0C694).opacity(0.24), Color(hex: 0x0F131A), Color.black],
                center: .center,
                startRadius: 20,
                endRadius: 520
            )
            .ignoresSafeArea()

            VStack(spacing: 20) {
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .fill(Color.white.opacity(0.08))
                    .frame(width: 180, height: 180)
                    .overlay(
                        Image(systemName: "music.note")
                            .font(.system(size: 56, weight: .light))
                            .foregroundStyle(Color(hex: 0xF0C694))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 28, style: .continuous)
                            .strokeBorder(Color.white.opacity(0.14), lineWidth: 1)
                    )
                VStack(spacing: 6) {
                    Text(title)
                        .font(WcFont.headlineLg)
                        .foregroundStyle(.white)
                        .lineLimit(2)
                        .multilineTextAlignment(.center)
                    if !artist.isEmpty {
                        Text(artist)
                            .font(WcFont.body)
                            .foregroundStyle(Color.white.opacity(0.72))
                            .lineLimit(1)
                    }
                }
                .padding(.horizontal, 32)
                HStack(spacing: 28) {
                    Button(action: onPrev) {
                        Image(systemName: "backward.fill").font(.system(size: 24)).foregroundStyle(.white.opacity(0.85))
                    }.buttonStyle(.plain)
                    Button(action: onPlayPause) {
                        Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 26))
                            .foregroundStyle(Color(hex: 0x0F131A))
                            .frame(width: 64, height: 64)
                            .background(Circle().fill(Color(hex: 0xF0C694)))
                    }.buttonStyle(.plain)
                    Button(action: onNext) {
                        Image(systemName: "forward.fill").font(.system(size: 24)).foregroundStyle(.white.opacity(0.85))
                    }.buttonStyle(.plain)
                }
            }
            .padding(.bottom, 54)
        }
    }
}

// MARK: - Touch-Origin Wake Bloom View

private struct WakeBloomRingShape: Shape {
    var progress: CGFloat
    var center: CGPoint

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let radius = 18 + progress * 72
        let box = CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2)
        return Path(ellipseIn: box)
    }
}

struct TouchOriginWakeBloomView: View {
    let origin: CGPoint?
    let onFinished: () -> Void
    @Environment(\.houseMotionLevel) private var motionLevel
    @State private var progress: CGFloat = 0

    var body: some View {
        if let pt = origin {
            let isStill = motionLevel == .still
            Group {
                if isStill {
                    Rectangle()
                        .strokeBorder(Color(hex: 0x588DFF).opacity(0.28), lineWidth: 2)
                        .ignoresSafeArea()
                } else {
                    let alpha = Double(1 - progress) * 0.24
                    WakeBloomRingShape(progress: progress, center: pt)
                        .stroke(Color(hex: 0x588DFF).opacity(alpha), lineWidth: 2)
                        .ignoresSafeArea()
                }
            }
            .allowsHitTesting(false)
            .task(id: "\(pt.x),\(pt.y)") {
                if isStill {
                    try? await Task.sleep(for: .milliseconds(220))
                    onFinished()
                } else {
                    progress = 0
                    withAnimation(HouseMotion.easeOut(duration: 0.32)) {
                        progress = 1
                    }
                    try? await Task.sleep(for: .milliseconds(340))
                    onFinished()
                }
            }
        }
    }
}

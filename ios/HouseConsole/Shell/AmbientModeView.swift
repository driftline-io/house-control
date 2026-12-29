import SwiftUI
import UIKit
import HouseCore

/// Full-screen Night Ambient Mode & procedural OLED Night Sky matching Android
/// `AmbientScreen.kt` + `NightSkyEngine.kt`.
/// Features burn-in pixel shift, sunrise alarm brightening ramp, live weather/battery/timer/media glance,
/// and automatic idle-timer wake lock.
struct AmbientModeView: View {
    @Environment(AppState.self) private var app
    @Environment(\.accessibilityReduceMotion) private var osReduceMotion
    @Environment(\.houseMotionLevel) private var motionLevel
    let onExit: (CGPoint?) -> Void

    @State private var activeDisplayMode: String = "auto" // "auto" | "clock" | "weather" | "photos" | "energy" | "now_playing"
    @State private var slideDirection: CGFloat = 1

    private var effectiveMotionLevel: MotionLevel {
        MotionLevel.resolve(pref: app.config.motionLevel, osReduced: osReduceMotion || motionLevel != .full)
    }

    private var reduceMotion: Bool { effectiveMotionLevel != .full }
    private var isStillMotion: Bool { effectiveMotionLevel == .still }

    private var hasActiveCountdownTimers: Bool {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        return app.config.entities.sharedTimers.contains {
            !$0.dismissed && ($0.remainingSec(nowMs: nowMs) > 0 || $0.isRinging(nowMs: nowMs))
        }
    }

    var body: some View {
        // Tick at 1Hz only while a countdown timer is active; otherwise 15s keeps the HH:MM
        // clock, alarms, and OLED burn-in shift accurate with 15× fewer body evaluations.
        TimelineView(.periodic(from: .now, by: hasActiveCountdownTimers ? 1.0 : 15.0)) { ctx in
            let now = ctx.date
            let nowMs = Int64(now.timeIntervalSince1970 * 1000)
            let minuteIdx = Int(now.timeIntervalSince1970 / 60.0)
            let shift = AmbientHelpers.pixelShiftOffset(minuteIndex: minuteIdx)
            let sunrise = AlarmEvaluator.sunriseProgress(alarms: app.localAlarms, now: now)
            let ringingAlarm = AlarmEvaluator.activeRingingAlarm(alarms: app.localAlarms, now: now)
            let activeTimers = app.config.entities.sharedTimers.filter { !$0.dismissed && ($0.remainingSec(nowMs: nowMs) > 0 || $0.isRinging(nowMs: nowMs)) }
            let playingMedia = app.visibleEntities.values.first { $0.domain == "media_player" && $0.state == "playing" }
            let energy = EnergySnapshot.from(config: app.config, entities: app.visibleEntities)
            let hour = app.homeCalendar.component(.hour, from: now)
            let isLateNight = hour >= 22 || hour < 6
            let rawCond = EntityResolver.currentWeatherCondition(config: app.config, entities: app.haState.entities) ?? "partlycloudy"
            let weatherTemp = EntityResolver.currentWeatherTemp(config: app.config, entities: app.haState.entities).map { "\(Int($0.rounded()))°" }
            let timeFmt = DateFormatter.ambientTimeFormatter
            let dateFmt = DateFormatter.ambientDateFormatter
            let resolvedMode: String = {
                if activeDisplayMode != "auto" { return activeDisplayMode }
                if playingMedia != nil { return "now_playing" }
                return ContextualAmbientResolver.resolveMode(
                    hour: hour,
                    rawCondition: rawCond,
                    isNight: isLateNight,
                    energyAvailable: energy.hasAnyData,
                    solarKw: energy.solarKw
                )
            }()
            let activeNap = LifeEventModesEngine.activeModes(config: app.config, nowMs: nowMs)
                .first(where: { $0.kind == LifeEventModesEngine.kindNap })
            let homeZone = app.haState.entities["zone.home"]
            let homeLat = homeZone?.double("latitude") ?? -33.8688
            let homeLon = homeZone?.double("longitude") ?? 151.2093
            let moonSummary = NightSkyEngine.moonPosition(jd: NightSkyEngine.julianDate(epochSec: now.timeIntervalSince1970)).phaseName

            ZStack {
                Color.black.ignoresSafeArea()

                Group {
                if resolvedMode == "now_playing", let mp = playingMedia {
                    AmbientNowPlayingFullView(
                        title: mp.str("media_title") ?? mp.name,
                        artist: mp.str("media_artist") ?? "",
                        isPlaying: mp.state == "playing",
                        onPrev: { Task { try? await app.ha.callService(domain: "media_player", service: "media_previous_track", entityId: mp.id) } },
                        onPlayPause: { Task { try? await app.ha.callService(domain: "media_player", service: "media_play_pause", entityId: mp.id) } },
                        onNext: { Task { try? await app.ha.callService(domain: "media_player", service: "media_next_track", entityId: mp.id) } }
                    )
                    .id("now_playing")
                    .transition(HouseMotion.ambientSlideTransition(direction: slideDirection, reduced: reduceMotion))
                } else if resolvedMode == "weather" {
                    AmbientWeatherMoodView(
                        condition: rawCond,
                        tempText: weatherTemp,
                        timeText: timeFmt.string(from: now),
                        dateText: dateFmt.string(from: now),
                        isNight: isLateNight,
                        isStill: isStillMotion || reduceMotion
                    )
                    .id("weather")
                    .transition(HouseMotion.ambientSlideTransition(direction: slideDirection, reduced: reduceMotion))
                } else if resolvedMode == "photos" {
                    AmbientPhotoFrameView(
                        image: nil,
                        timeText: timeFmt.string(from: now),
                        dateText: dateFmt.string(from: now),
                        weatherText: weatherTemp.map { "\($0) · \(rawCond.capitalized)" },
                        isStill: isStillMotion || reduceMotion
                    )
                    .id("photos")
                    .transition(HouseMotion.ambientSlideTransition(direction: slideDirection, reduced: reduceMotion))
                } else if resolvedMode == "energy" {
                    Group {
                        AmbientEnergyCanvas(energy: energy, isStill: isStillMotion || reduceMotion)
                            .ignoresSafeArea()

                        ambientEnergyContent(now: now, sunrise: sunrise, energy: energy, shift: shift, minuteIdx: minuteIdx)
                    }
                    .id("energy")
                    .transition(HouseMotion.ambientSlideTransition(direction: slideDirection, reduced: reduceMotion))
                } else {
                    Group {
                        // Astronomical J2000 Night Sky + Moon & Planets + optional sunrise ramp glow
                        NightSkyCanvas(
                            now: now,
                            latDeg: homeLat,
                            lonDeg: homeLon,
                            sunriseProgress: sunrise,
                            isStill: isStillMotion || reduceMotion
                        )
                        .ignoresSafeArea()

                        // Main ambient clock & status cluster sharing the exact same hero header anchor & scale
                        VStack(spacing: 18) {
                        ambientHeroHeader(
                            now: now,
                            sunrise: sunrise,
                            eyebrow: "LIVE SKY · \(moonSummary.uppercased())",
                            eyebrowDot: Color(hex: 0x818CF8)
                        )

                        // Indoor + Battery glance row (weather is already inside the shared hero header)
                        HStack(spacing: 18) {
                            if let indoorC = app.indoorAverageTempC {
                                HStack(spacing: 5) {
                                    Image(systemName: "house.fill")
                                        .font(.system(size: 13))
                                        .foregroundStyle(Color.white.opacity(0.45))
                                    Text("In \(HouseUnits.formatCanonicalTempC(indoorC, prefs: app.unitPrefs, decimals: 0, includeUnit: false))")
                                        .font(WcFont.body)
                                        .foregroundStyle(Color.white.opacity(0.65))
                                }
                            }
                            if let soc = energy.soc {
                                HStack(spacing: 5) {
                                    Image(systemName: "bolt.fill")
                                        .font(.system(size: 13))
                                        .foregroundStyle(Color(hex: 0x2FD494).opacity(0.85))
                                    Text("\(Int(soc.rounded()))%")
                                        .font(WcFont.body)
                                        .foregroundStyle(Color.white.opacity(0.65))
                                }
                            }
                        }

                        // Active timer pill
                        if let firstTimer = activeTimers.first {
                            let rem = TimerMath.remainingSeconds(for: firstTimer, nowMs: nowMs)
                            let ringing = TimerMath.isFinished(firstTimer, nowMs: nowMs)
                            HStack(spacing: 8) {
                                Image(systemName: ringing ? "bell.and.waves.left.and.right.fill" : "timer")
                                    .foregroundStyle(ringing ? Color(hex: 0xF25F58) : WcTokens.amberHex)
                                Text(firstTimer.label.isEmpty ? "Timer" : firstTimer.label)
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(Color.white.opacity(0.85))
                                    .lineLimit(1)
                                Text(ringing ? "Done!" : TimerMath.formatCountdown(seconds: rem))
                                    .font(WcFont.bodySmSemi)
                                    .monospacedDigit()
                                    .foregroundStyle(ringing ? Color(hex: 0xF25F58) : WcTokens.amberHex)
                                    .lineLimit(1)
                                    .fixedSize(horizontal: true, vertical: false)
                            }
                            .padding(.horizontal, 16)
                            .padding(.vertical, 9)
                            .background(Capsule().fill(Color.white.opacity(0.08)))
                            .overlay(Capsule().strokeBorder(Color.white.opacity(0.12), lineWidth: 1))
                        }

                        // Now playing mini pill
                        if let mp = playingMedia {
                            HStack(spacing: 10) {
                                Image(systemName: "music.note")
                                    .foregroundStyle(Color(hex: 0x649EFF))
                                Text(mp.str("media_title") ?? mp.name)
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(Color.white.opacity(0.78))
                                    .lineLimit(1)
                                Button {
                                    Haptics.light()
                                    Task {
                                        try? await app.ha.callService(domain: "media_player", service: "media_play_pause", entityId: mp.id)
                                    }
                                } label: {
                                    Image(systemName: "pause.fill")
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundStyle(.white)
                                        .padding(6)
                                        .background(Circle().fill(Color.white.opacity(0.14)))
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(Capsule().fill(Color.white.opacity(0.07)))
                        }

                        Spacer()
                    }
                    .padding(.top, 56)
                    .padding(.horizontal, 24)
                    .padding(.bottom, 74)
                    .offset(x: shift.dx, y: shift.dy)
                    .animation(reduceMotion ? nil : HouseMotion.easeOut(duration: 2.0), value: minuteIdx)
                    }
                    .id("clock")
                    .transition(HouseMotion.ambientSlideTransition(direction: slideDirection, reduced: reduceMotion))
                }
                }
                .animation(
                    HouseMotion.easeOut(duration: reduceMotion ? HouseMotion.micro : HouseMotion.ambientAuto),
                    value: resolvedMode
                )

                // #6 Melatonin-safe subtle warm red-shift veil during deep late-night
                if isLateNight && resolvedMode != "energy" {
                    Color(hex: 0x3B0A0A)
                        .opacity(0.14)
                        .ignoresSafeArea()
                        .allowsHitTesting(false)
                }

                // #6 Active Nap badge on Ambient display
                if let nap = activeNap {
                    VStack {
                        HStack {
                            HStack(spacing: 7) {
                                Circle().fill(Color(hex: 0x818CF8)).frame(width: 7, height: 7)
                                Text("Shh · \(nap.areaName.isBlank ? "Nap" : nap.areaName)")
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(.white)
                                    .lineLimit(1)
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(Capsule().fill(Color.black.opacity(0.62)))
                            .overlay(Capsule().strokeBorder(Color(hex: 0x818CF8).opacity(0.55), lineWidth: 1))
                            Spacer()
                        }
                        .padding(.top, 54)
                        .padding(.horizontal, 20)
                        Spacer()
                    }
                    .allowsHitTesting(false)
                }

                // Bottom ambient display switcher (Auto / Sky / Energy)
                VStack {
                    Spacer()
                    HStack(spacing: 6) {
                        ambientModeChip(id: "auto", label: "Auto", accent: Color(hex: 0x4DB6F2))
                        ambientModeChip(id: "clock", label: "Sky", accent: Color(hex: 0x818CF8))
                        ambientModeChip(id: "weather", label: "Weather", accent: Color(hex: 0x38BDF8))
                        ambientModeChip(id: "photos", label: "Photos", accent: Color(hex: 0xF59E0B))
                        ambientModeChip(id: "energy", label: "Energy", accent: Color(hex: 0x2FD494))
                    }
                    .padding(.horizontal, 6)
                    .padding(.vertical, 4)
                    .background(Capsule().fill(Color.black.opacity(0.48)))
                    .overlay(Capsule().strokeBorder(Color.white.opacity(0.14), lineWidth: 1))
                    .padding(.bottom, 20)
                }

                // Active Ringing Alarm Overlay
                if let alarm = ringingAlarm {
                    VStack(spacing: 16) {
                        Image(systemName: "alarm.waves.left.and.right.fill")
                            .font(.system(size: 42))
                            .foregroundStyle(WcTokens.amberHex)
                        Text(alarm.label.isEmpty ? "Alarm" : alarm.label)
                            .font(WcFont.headlineLg)
                            .foregroundStyle(.white)
                            .lineLimit(2)
                            .multilineTextAlignment(.center)
                        HStack(spacing: 14) {
                            Button {
                                Haptics.medium()
                                app.snoozeLocalAlarm(alarm.id, minutes: 9)
                            } label: {
                                Text("Snooze 9m")
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(.white)
                                    .lineLimit(1)
                                    .fixedSize(horizontal: true, vertical: false)
                                    .padding(.horizontal, 22)
                                    .padding(.vertical, 13)
                                    .background(Capsule().fill(Color.white.opacity(0.18)))
                            }
                            .buttonStyle(.plain)

                            Button {
                                Haptics.success()
                                app.dismissLocalAlarm(alarm.id, at: now)
                            } label: {
                                Text("Dismiss")
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(Color(hex: 0x111315))
                                    .lineLimit(1)
                                    .fixedSize(horizontal: true, vertical: false)
                                    .padding(.horizontal, 26)
                                    .padding(.vertical, 13)
                                    .background(Capsule().fill(WcTokens.amberHex))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(28)
                    .background(RoundedRectangle(cornerRadius: 28, style: .continuous).fill(Color.black.opacity(0.88)))
                    .overlay(RoundedRectangle(cornerRadius: 28, style: .continuous).strokeBorder(WcTokens.amberHex.opacity(0.5), lineWidth: 1))
                }
            }
            .contentShape(Rectangle())
            .gesture(
                SpatialTapGesture().onEnded { value in
                    if ringingAlarm == nil {
                        Haptics.light()
                        onExit(value.location)
                    }
                }
            )
            .gesture(
                DragGesture(minimumDistance: 30)
                    .onEnded { value in
                        if value.translation.height < -40 && ringingAlarm == nil {
                            Haptics.light()
                            onExit(nil)
                        }
                    }
            )
        }
        .statusBarHidden(true)
        .onAppear {
            UIApplication.shared.isIdleTimerDisabled = true
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = app.keepScreenAwake
        }
    }

    // MARK: - Unified Ambient Hero Header & Energy Display

    private func ambientHeroHeader(now: Date, sunrise: Double, eyebrow: String, eyebrowDot: Color) -> some View {
        VStack(spacing: 8) {
            HStack(spacing: 6) {
                Circle()
                    .fill(eyebrowDot)
                    .frame(width: 6, height: 6)
                Text(eyebrow)
                    .font(WcFont.micro.weight(.semibold))
                    .tracking(1.4)
                    .foregroundStyle(Color.white.opacity(0.64))
                    .lineLimit(1)
            }
            .frame(height: 18)

            Text(now, format: .dateTime.hour(.twoDigits(amPM: .omitted)).minute(.twoDigits))
                .font(WcFont.light(88))
                .monospacedDigit()
                .foregroundStyle(Color.white.opacity(sunrise > 0.2 ? 0.96 : 0.90))
                .shadow(color: Color.black.opacity(0.55), radius: 12, x: 0, y: 4)

            Text(now, format: .dateTime.weekday(.wide).day().month(.wide))
                .font(WcFont.regular(18))
                .foregroundStyle(Color.white.opacity(0.68))

            if let tempC = app.currentWeatherTempC {
                HStack(spacing: 7) {
                    Image(systemName: DomainHelpers.weatherSymbol(app.currentWeatherCondition))
                        .foregroundStyle(WcTokens.amberHex.opacity(0.9))
                    Text(HouseUnits.formatCanonicalTempC(tempC, prefs: app.unitPrefs, decimals: 0, includeUnit: false))
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(Color.white.opacity(0.88))
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .background(Capsule().fill(Color.white.opacity(0.08)))
                .overlay(Capsule().strokeBorder(Color.white.opacity(0.14), lineWidth: 1))
                .padding(.top, 4)
            }
        }
    }

    private func ambientModeChip(id: String, label: String, accent: Color) -> some View {
        let active = activeDisplayMode == id
        let order = ["auto": 0, "clock": 1, "energy": 2]
        return Button {
            Haptics.selection()
            let curIdx = order[activeDisplayMode] ?? 0
            let nextIdx = order[id] ?? 0
            slideDirection = nextIdx >= curIdx ? 1 : -1
            withAnimation(HouseMotion.easeOut(duration: reduceMotion ? HouseMotion.micro : HouseMotion.slow)) {
                activeDisplayMode = id
            }
        } label: {
            Text(label)
                .font(WcFont.micro.weight(.semibold))
                .foregroundStyle(active ? Color.white : Color.white.opacity(0.58))
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(Capsule().fill(active ? accent.opacity(0.28) : Color.clear))
                .overlay(Capsule().strokeBorder(active ? accent.opacity(0.52) : Color.clear, lineWidth: 1))
                .animation(HouseMotion.springColor, value: active)
        }
        .buttonStyle(.plain)
    }

    private func ambientEnergyContent(now: Date, sunrise: Double, energy: EnergySnapshot, shift: (dx: Double, dy: Double), minuteIdx: Int) -> some View {
        let eyebrow = energy.soc.map { "LIVE ENERGY · BATTERY \(Int($0.rounded()))%" } ?? "LIVE ENERGY"

        return VStack(spacing: 16) {
            ambientHeroHeader(
                now: now,
                sunrise: sunrise,
                eyebrow: eyebrow,
                eyebrowDot: Color(hex: 0x2FD494)
            )

            Spacer()

            if !energy.hasAnyData {
                VStack(spacing: 10) {
                    Image(systemName: "bolt.circle")
                        .font(.system(size: 42))
                        .foregroundStyle(Color(hex: 0x2FD494))
                    Text("Energy Flow Ambient")
                        .font(WcFont.headlineSm)
                        .foregroundStyle(.white)
                    Text("Configure solar, battery, or grid sensors to view live energy flow.")
                        .font(WcFont.bodySm)
                        .foregroundStyle(Color.white.opacity(0.6))
                        .multilineTextAlignment(.center)
                }
                .padding(.horizontal, 24)
            } else {
                AmbientEnergyFlowDiagram(energy: energy, isStill: isStillMotion)
                    .frame(maxWidth: 480, minHeight: 280, maxHeight: 350)
            }

            Spacer()
        }
        .padding(.top, 56)
        .padding(.horizontal, 24)
        .padding(.bottom, 74)
        .offset(x: shift.dx, y: shift.dy)
        .animation(reduceMotion ? nil : .easeInOut(duration: 2.0), value: minuteIdx)
    }

    // MARK: - Animated kW-Scaled Energy Conduit Diagram

    @MainActor
    private final class ConduitFrameDriver {
        var animator = EnergyConduitAnimator()
        var lastTimestamp: TimeInterval?

        func advance(now: TimeInterval, flows: AmbientEnergyFlows) {
            let dt: Double
            if let last = lastTimestamp {
                dt = min(max(now - last, 0.0), 0.05)
            } else {
                dt = 1.0 / 30.0
            }
            lastTimestamp = now
            if dt > 0 {
                animator.step(dtSec: dt, flows: flows)
            }
        }
    }

    private struct AmbientEnergyFlowDiagram: View {
        let energy: EnergySnapshot
        var isStill: Bool = false
        @State private var driver = ConduitFrameDriver()

        private enum CardinalPort { case top12, right3, bottom6, left9 }

        private func formatKw(_ kw: Double?) -> String {
            guard let kw else { return "—" }
            let a = abs(kw)
            if a < 1.0 { return "\(Int((a * 1000.0).rounded())) W" }
            return String(format: "%.2f kW", a)
        }

        private func portPoint(_ center: CGPoint, radius: CGFloat, port: CardinalPort) -> CGPoint {
            switch port {
            case .top12: return CGPoint(x: center.x, y: center.y - radius)
            case .right3: return CGPoint(x: center.x + radius, y: center.y)
            case .bottom6: return CGPoint(x: center.x, y: center.y + radius)
            case .left9: return CGPoint(x: center.x - radius, y: center.y)
            }
        }

        private func lerpPoint(_ a: CGPoint, _ b: CGPoint, _ t: Double) -> CGPoint {
            CGPoint(x: a.x + (b.x - a.x) * t, y: a.y + (b.y - a.y) * t)
        }

        private func evalCubic(_ p0: CGPoint, _ c1: CGPoint, _ c2: CGPoint, _ p3: CGPoint, t: Double) -> CGPoint {
            let u = 1.0 - t
            let uu = u * u
            let tt = t * t
            let uuu = uu * u
            let ttt = tt * t
            return CGPoint(
                x: uuu * p0.x + 3.0 * uu * t * c1.x + 3.0 * u * tt * c2.x + ttt * p3.x,
                y: uuu * p0.y + 3.0 * uu * t * c1.y + 3.0 * u * tt * c2.y + ttt * p3.y
            )
        }

        private func sliceCubic(
            _ p0: CGPoint, _ c1: CGPoint, _ c2: CGPoint, _ p3: CGPoint,
            t0: Double, t1: Double
        ) -> (CGPoint, CGPoint, CGPoint, CGPoint) {
            let a = min(max(t0, 0.0), 1.0)
            let b = min(max(t1, a), 1.0)
            if b <= a + 1e-5 {
                let pt = evalCubic(p0, c1, c2, p3, t: a)
                return (pt, pt, pt, pt)
            }
            let p01 = lerpPoint(p0, c1, b)
            let p12 = lerpPoint(c1, c2, b)
            let p23 = lerpPoint(c2, p3, b)
            let p012 = lerpPoint(p01, p12, b)
            let p123 = lerpPoint(p12, p23, b)
            let endPt = lerpPoint(p012, p123, b)
            if a <= 1e-5 {
                return (p0, p01, p012, endPt)
            }
            let u = min(max(a / b, 0.0), 1.0)
            let q01 = lerpPoint(p0, p01, u)
            let q12 = lerpPoint(p01, p012, u)
            let q23 = lerpPoint(p012, endPt, u)
            let q012 = lerpPoint(q01, q12, u)
            let q123 = lerpPoint(q12, q23, u)
            let startPt = lerpPoint(q012, q123, u)
            return (startPt, q123, q23, endPt)
        }

        private func blendRGB(_ a: (Double, Double, Double), _ b: (Double, Double, Double), _ t: Double, opacity: Double) -> Color {
            let k = min(max(t, 0.0), 1.0)
            return Color(
                red: a.0 + (b.0 - a.0) * k,
                green: a.1 + (b.1 - a.1) * k,
                blue: a.2 + (b.2 - a.2) * k,
                opacity: opacity
            )
        }

        var body: some View {
            let solar = max(energy.solarKw ?? 0, 0)
            let load = max(energy.loadKw ?? 0, 0)
            let bat = energy.batteryKw ?? 0
            let imp = max(energy.importKw ?? 0, 0)
            let exp = max(energy.exportKw ?? 0, 0)
            let flows = AmbientEnergyFlows.from(energy)
            let showEv = flows.homeToEv > 0.05 || driver.animator.hasVisibleState(.homeEv)

            GeometryReader { geo in
                let w = max(geo.size.width, 240)
                let h = max(geo.size.height, 240)
                let nodeR = min(44.0, max(32.0, min(w * 0.11, h * 0.14)))
                let homeR = nodeR * 1.16

                let pSolar = CGPoint(x: w * 0.50, y: nodeR + 8)
                let midY = showEv ? h * 0.50 : h * 0.66
                let sideXOffset = max(nodeR + 8, w * 0.14)
                let pBat = CGPoint(x: sideXOffset, y: midY)
                let pHome = CGPoint(x: w * 0.50, y: midY)
                let pGrid = CGPoint(x: w - sideXOffset, y: midY)
                let pEv = CGPoint(x: w * 0.50, y: h - nodeR - 6)

                ZStack {
                    if isStill {
                        Canvas { graphics, _ in
                            for stepIdx in 0..<24 {
                                driver.advance(now: Double(stepIdx) * 0.05, flows: flows)
                            }
                            renderEnergyCanvas(graphics: &graphics, anim: driver.animator)
                        }
                    } else {
                        TimelineView(.animation(minimumInterval: 1.0 / 30.0)) { ctx in
                            let now = ctx.date.timeIntervalSinceReferenceDate
                            Canvas { graphics, _ in
                                driver.advance(now: now, flows: flows)
                                renderEnergyCanvas(graphics: &graphics, anim: driver.animator)
                            }
                        }
                    }
                            let anim = driver.animator

                            let rgbSolar = (0.96, 0.62, 0.04)   // #F2AE30
                            let rgbHome = (0.38, 0.65, 0.98)    // #649EFF
                            let rgbBatChg = (0.13, 0.77, 0.37)  // #2FD494
                            let rgbBatDis = (0.18, 0.83, 0.75)  // #2BC4B2
                            let rgbGridImp = (0.22, 0.74, 0.97) // #4DB6F2
                            let rgbGridExp = (0.66, 0.33, 0.97) // #9387F7
                            let rgbEv = HouseMotion.evRoseRGB     // #EC6E8A (parity with Android/TV/Wear)

                            func drawConduit(
                                _ id: EnergyConduitId,
                                from: CGPoint,
                                to: CGPoint,
                                c1: CGPoint,
                                c2: CGPoint,
                                startRGB: (Double, Double, Double),
                                endRGB: (Double, Double, Double),
                                drawDormantGuide: Bool = true
                            ) {
                                if drawDormantGuide {
                                    var guide = Path()
                                    guide.move(to: from)
                                    guide.addCurve(to: to, control1: c1, control2: c2)
                                    graphics.stroke(
                                        guide,
                                        with: .color(Color.white.opacity(0.075)),
                                        style: StrokeStyle(lineWidth: 1.1, lineCap: .round, dash: [4, 7])
                                    )
                                }

                                let ch = anim.channel(id)
                                guard ch.hasVisibleState else { return }

                                let startCol = blendRGB(startRGB, endRGB, 0, opacity: 1)
                                let endCol = blendRGB(startRGB, endRGB, 1, opacity: 1)

                                // 1. Active / draining Bezier segments scaled by live kW intensity
                                for seg in ch.segments {
                                    if seg.headT - seg.tailT <= 0.002 { continue }
                                    let (sp0, sc1, sc2, sp3) = sliceCubic(from, c1, c2, to, t0: seg.tailT, t1: seg.headT)
                                    var sub = Path()
                                    sub.move(to: sp0)
                                    sub.addCurve(to: sp3, control1: sc1, control2: sc2)

                                    let coreW = 1.5 + 2.5 * seg.intensity
                                    let glowW = coreW * 3.3
                                    let glowAlpha = 0.14 + 0.12 * seg.intensity

                                    graphics.stroke(
                                        sub,
                                        with: .linearGradient(
                                            Gradient(colors: [startCol.opacity(glowAlpha), endCol.opacity(glowAlpha)]),
                                            startPoint: from,
                                            endPoint: to
                                        ),
                                        style: StrokeStyle(lineWidth: glowW, lineCap: .round)
                                    )
                                    graphics.stroke(
                                        sub,
                                        with: .linearGradient(
                                            Gradient(colors: [startCol, endCol]),
                                            startPoint: from,
                                            endPoint: to
                                        ),
                                        style: StrokeStyle(lineWidth: coreW, lineCap: .round)
                                    )
                                }

                                // 2. Contact pins at source and destination
                                let pinR: CGFloat = 2.4
                                let srcPin = ch.sourcePinAlpha()
                                if srcPin > 0.01 {
                                    graphics.fill(
                                        Path(ellipseIn: CGRect(x: from.x - pinR, y: from.y - pinR, width: pinR * 2, height: pinR * 2)),
                                        with: .color(startCol.opacity(srcPin))
                                    )
                                }
                                let dstPin = ch.destPinAlpha()
                                if dstPin > 0.01 {
                                    graphics.fill(
                                        Path(ellipseIn: CGRect(x: to.x - pinR, y: to.y - pinR, width: pinR * 2, height: pinR * 2)),
                                        with: .color(endCol.opacity(dstPin))
                                    )
                                }

                                // 3. In-flight luminous comet-tail dots (speed + count driven by kW)
                                for p in ch.particles {
                                    let headR = 2.5 + 1.8 * p.intensity
                                    let trailStep = min(0.014 + 0.012 * p.intensity, 0.024)
                                    var minTrailT = 0.0
                                    for seg in ch.segments {
                                        if p.t >= seg.tailT - 0.03 && p.t <= seg.headT + 0.03 {
                                            minTrailT = seg.tailT
                                            break
                                        }
                                    }
                                    for step in stride(from: 3, through: 0, by: -1) {
                                        let tt = min(max(p.t - Double(step) * trailStep, minTrailT), 1.0)
                                        let pt = evalCubic(from, c1, c2, to, t: tt)
                                        let fade = 1.0 - Double(step) * 0.24
                                        let edgeFade = min(max(min(tt, 1.0 - tt) * 8.0, 0.0), 1.0)
                                        let alpha = fade * edgeFade
                                        if alpha <= 0.01 { continue }
                                        if step == 0 {
                                            let haloR = headR * 2.3
                                            graphics.fill(
                                                Path(ellipseIn: CGRect(x: pt.x - haloR, y: pt.y - haloR, width: haloR * 2, height: haloR * 2)),
                                                with: .color(blendRGB(startRGB, endRGB, tt, opacity: 0.36 * alpha))
                                            )
                                            let coreDotR = headR * 0.74
                                            graphics.fill(
                                                Path(ellipseIn: CGRect(x: pt.x - coreDotR, y: pt.y - coreDotR, width: coreDotR * 2, height: coreDotR * 2)),
                                                with: .color(Color.white.opacity(0.95 * alpha))
                                            )
                                        } else {
                                            let trailR = headR * (0.82 - Double(step) * 0.16)
                                            graphics.fill(
                                                Path(ellipseIn: CGRect(x: pt.x - trailR, y: pt.y - trailR, width: trailR * 2, height: trailR * 2)),
                                                with: .color(blendRGB(startRGB, endRGB, tt, opacity: 0.55 * alpha))
                                            )
                                        }
                                    }
                                }
                            }

                            func drawCardinal(
                                _ id: EnergyConduitId,
                                fromCenter: CGPoint, fromR: CGFloat, fromPort: CardinalPort,
                                toCenter: CGPoint, toR: CGFloat, toPort: CardinalPort,
                                startRGB: (Double, Double, Double),
                                endRGB: (Double, Double, Double),
                                drawDormantGuide: Bool = true
                            ) {
                                let from = portPoint(fromCenter, radius: fromR, port: fromPort)
                                let to = portPoint(toCenter, radius: toR, port: toPort)
                                let fromHoriz = fromPort == .left9 || fromPort == .right3
                                let toHoriz = toPort == .left9 || toPort == .right3
                                let c1: CGPoint
                                let c2: CGPoint
                                if fromHoriz && !toHoriz {
                                    let k: CGFloat = 0.552
                                    let dySign: CGFloat = toPort == .top12 ? -1 : 1
                                    let dy = max(abs(to.y - from.y), 18)
                                    c1 = CGPoint(x: from.x + (to.x - from.x) * k, y: from.y)
                                    c2 = CGPoint(x: to.x, y: to.y + dySign * dy * k)
                                } else if !fromHoriz && toHoriz {
                                    let k: CGFloat = 0.552
                                    let dySign: CGFloat = fromPort == .bottom6 ? 1 : -1
                                    let dy = max(abs(to.y - from.y), 18)
                                    c1 = CGPoint(x: from.x, y: from.y + dySign * dy * k)
                                    c2 = CGPoint(x: to.x + (from.x - to.x) * k, y: to.y)
                                } else if fromHoriz && toHoriz {
                                    let midX = (from.x + to.x) * 0.5
                                    c1 = CGPoint(x: midX, y: from.y)
                                    c2 = CGPoint(x: midX, y: to.y)
                                } else {
                                    let midY = (from.y + to.y) * 0.5
                                    c1 = CGPoint(x: from.x, y: midY)
                                    c2 = CGPoint(x: to.x, y: midY)
                                }
                                drawConduit(id, from: from, to: to, c1: c1, c2: c2, startRGB: startRGB, endRGB: endRGB, drawDormantGuide: drawDormantGuide)
                            }

                            // Primary directional conduits
                            drawCardinal(.solarHome, fromCenter: pSolar, fromR: nodeR, fromPort: .bottom6, toCenter: pHome, toR: homeR, toPort: .top12, startRGB: rgbSolar, endRGB: rgbHome)
                            drawCardinal(.solarBattery, fromCenter: pSolar, fromR: nodeR, fromPort: .left9, toCenter: pBat, toR: nodeR, toPort: .top12, startRGB: rgbSolar, endRGB: rgbBatChg)
                            drawCardinal(.solarGrid, fromCenter: pSolar, fromR: nodeR, fromPort: .right3, toCenter: pGrid, toR: nodeR, toPort: .top12, startRGB: rgbSolar, endRGB: rgbGridExp)
                            drawCardinal(.batteryHome, fromCenter: pBat, fromR: nodeR, fromPort: .right3, toCenter: pHome, toR: homeR, toPort: .left9, startRGB: rgbBatDis, endRGB: rgbHome)
                            drawCardinal(.gridHome, fromCenter: pGrid, fromR: nodeR, fromPort: .left9, toCenter: pHome, toR: homeR, toPort: .right3, startRGB: rgbGridImp, endRGB: rgbHome)

                            // U-arch beneath Home for Grid <-> Battery direct flow
                            let gSix = portPoint(pGrid, radius: nodeR, port: .bottom6)
                            let bSix = portPoint(pBat, radius: nodeR, port: .bottom6)
                            let archDipY = min(h - 8, gSix.y + nodeR * 1.45)
                            if flows.gridToBattery > 0.05 || anim.hasVisibleState(.gridBattery) {
                                drawConduit(.gridBattery, from: gSix, to: bSix, c1: CGPoint(x: gSix.x, y: archDipY), c2: CGPoint(x: bSix.x, y: archDipY), startRGB: rgbGridImp, endRGB: rgbBatChg, drawDormantGuide: false)
                            }
                            if flows.batteryToGrid > 0.05 || anim.hasVisibleState(.batteryGrid) {
                                drawConduit(.batteryGrid, from: bSix, to: gSix, c1: CGPoint(x: bSix.x, y: archDipY), c2: CGPoint(x: gSix.x, y: archDipY), startRGB: rgbBatDis, endRGB: rgbGridExp, drawDormantGuide: false)
                            }
                            if showEv {
                                drawCardinal(.homeEv, fromCenter: pHome, fromR: homeR, fromPort: .bottom6, toCenter: pEv, toR: nodeR, toPort: .top12, startRGB: rgbHome, endRGB: rgbEv)
                            }
                        }

                        // Closed helper for live and MotionLevel.still Canvas rendering
                        func renderEnergyCanvas(graphics: inout GraphicsContext, anim: EnergyConduitAnimator) {
                            let rgbSolar = (0.96, 0.62, 0.04)   // #F2AE30
                            let rgbHome = (0.38, 0.65, 0.98)    // #649EFF
                            let rgbBatChg = (0.13, 0.77, 0.37)  // #2FD494
                            let rgbBatDis = (0.18, 0.83, 0.75)  // #2BC4B2
                            let rgbGridImp = (0.22, 0.74, 0.97) // #4DB6F2
                            let rgbGridExp = (0.66, 0.33, 0.97) // #9387F7
                            let rgbEv = HouseMotion.evRoseRGB     // #EC6E8A

                            func drawStaticConduit(
                                _ id: EnergyConduitId,
                                from: CGPoint,
                                to: CGPoint,
                                c1: CGPoint,
                                c2: CGPoint,
                                startRGB: (Double, Double, Double),
                                endRGB: (Double, Double, Double),
                                drawDormantGuide: Bool = true
                            ) {
                                if drawDormantGuide {
                                    var guide = Path()
                                    guide.move(to: from)
                                    guide.addCurve(to: to, control1: c1, control2: c2)
                                    graphics.stroke(
                                        guide,
                                        with: .color(Color.white.opacity(0.075)),
                                        style: StrokeStyle(lineWidth: 1.1, lineCap: .round, dash: [4, 7])
                                    )
                                }
                                let ch = anim.channel(id)
                                guard ch.hasVisibleState else { return }
                                let startCol = blendRGB(startRGB, endRGB, 0, opacity: 1)
                                let endCol = blendRGB(startRGB, endRGB, 1, opacity: 1)
                                for seg in ch.segments {
                                    if seg.headT - seg.tailT <= 0.002 { continue }
                                    let (sp0, sc1, sc2, sp3) = sliceCubic(from, c1, c2, to, t0: seg.tailT, t1: seg.headT)
                                    var sub = Path()
                                    sub.move(to: sp0)
                                    sub.addCurve(to: sp3, control1: sc1, control2: sc2)
                                    let coreW = 1.5 + 2.5 * seg.intensity
                                    let glowW = coreW * 3.3
                                    let glowAlpha = 0.14 + 0.12 * seg.intensity
                                    graphics.stroke(
                                        sub,
                                        with: .linearGradient(Gradient(colors: [startCol.opacity(glowAlpha), endCol.opacity(glowAlpha)]), startPoint: from, endPoint: to),
                                        style: StrokeStyle(lineWidth: glowW, lineCap: .round)
                                    )
                                    graphics.stroke(
                                        sub,
                                        with: .linearGradient(Gradient(colors: [startCol, endCol]), startPoint: from, endPoint: to),
                                        style: StrokeStyle(lineWidth: coreW, lineCap: .round)
                                    )
                                }
                                let pinR: CGFloat = 2.4
                                let srcPin = ch.sourcePinAlpha()
                                if srcPin > 0.01 {
                                    graphics.fill(Path(ellipseIn: CGRect(x: from.x - pinR, y: from.y - pinR, width: pinR * 2, height: pinR * 2)), with: .color(startCol.opacity(srcPin)))
                                }
                                let dstPin = ch.destPinAlpha()
                                if dstPin > 0.01 {
                                    graphics.fill(Path(ellipseIn: CGRect(x: to.x - pinR, y: to.y - pinR, width: pinR * 2, height: pinR * 2)), with: .color(endCol.opacity(dstPin)))
                                }
                                for p in ch.particles {
                                    let headR = 2.5 + 1.8 * p.intensity
                                    let trailStep = min(0.014 + 0.012 * p.intensity, 0.024)
                                    var minTrailT = 0.0
                                    for seg in ch.segments where p.t >= seg.tailT - 0.03 && p.t <= seg.headT + 0.03 {
                                        minTrailT = seg.tailT
                                        break
                                    }
                                    for step in stride(from: 3, through: 0, by: -1) {
                                        let tt = min(max(p.t - Double(step) * trailStep, minTrailT), 1.0)
                                        let pt = evalCubic(from, c1, c2, to, t: tt)
                                        let fade = 1.0 - Double(step) * 0.24
                                        let edgeFade = min(max(min(tt, 1.0 - tt) * 8.0, 0.0), 1.0)
                                        let alpha = fade * edgeFade
                                        if alpha <= 0.01 { continue }
                                        if step == 0 {
                                            let haloR = headR * 2.3
                                            graphics.fill(Path(ellipseIn: CGRect(x: pt.x - haloR, y: pt.y - haloR, width: haloR * 2, height: haloR * 2)), with: .color(blendRGB(startRGB, endRGB, tt, opacity: 0.36 * alpha)))
                                            let coreDotR = headR * 0.74
                                            graphics.fill(Path(ellipseIn: CGRect(x: pt.x - coreDotR, y: pt.y - coreDotR, width: coreDotR * 2, height: coreDotR * 2)), with: .color(Color.white.opacity(0.95 * alpha)))
                                        } else {
                                            let trailR = headR * (0.82 - Double(step) * 0.16)
                                            graphics.fill(Path(ellipseIn: CGRect(x: pt.x - trailR, y: pt.y - trailR, width: trailR * 2, height: trailR * 2)), with: .color(blendRGB(startRGB, endRGB, tt, opacity: 0.55 * alpha)))
                                        }
                                    }
                                }
                            }

                            func drawStaticCardinal(
                                _ id: EnergyConduitId,
                                fromCenter: CGPoint, fromR: CGFloat, fromPort: CardinalPort,
                                toCenter: CGPoint, toR: CGFloat, toPort: CardinalPort,
                                startRGB: (Double, Double, Double),
                                endRGB: (Double, Double, Double),
                                drawDormantGuide: Bool = true
                            ) {
                                let from = portPoint(fromCenter, radius: fromR, port: fromPort)
                                let to = portPoint(toCenter, radius: toR, port: toPort)
                                let fromHoriz = fromPort == .left9 || fromPort == .right3
                                let toHoriz = toPort == .left9 || toPort == .right3
                                let c1: CGPoint
                                let c2: CGPoint
                                if fromHoriz && !toHoriz {
                                    let k: CGFloat = 0.552
                                    let dySign: CGFloat = toPort == .top12 ? -1 : 1
                                    let dy = max(abs(to.y - from.y), 18)
                                    c1 = CGPoint(x: from.x + (to.x - from.x) * k, y: from.y)
                                    c2 = CGPoint(x: to.x, y: to.y + dySign * dy * k)
                                } else if !fromHoriz && toHoriz {
                                    let k: CGFloat = 0.552
                                    let dySign: CGFloat = fromPort == .bottom6 ? 1 : -1
                                    let dy = max(abs(to.y - from.y), 18)
                                    c1 = CGPoint(x: from.x, y: from.y + dySign * dy * k)
                                    c2 = CGPoint(x: to.x + (from.x - to.x) * k, y: to.y)
                                } else if fromHoriz && toHoriz {
                                    let midX = (from.x + to.x) * 0.5
                                    c1 = CGPoint(x: midX, y: from.y)
                                    c2 = CGPoint(x: midX, y: to.y)
                                } else {
                                    let midY = (from.y + to.y) * 0.5
                                    c1 = CGPoint(x: from.x, y: midY)
                                    c2 = CGPoint(x: to.x, y: midY)
                                }
                                drawStaticConduit(id, from: from, to: to, c1: c1, c2: c2, startRGB: startRGB, endRGB: endRGB, drawDormantGuide: drawDormantGuide)
                            }

                            drawStaticCardinal(.solarHome, fromCenter: pSolar, fromR: nodeR, fromPort: .bottom6, toCenter: pHome, toR: homeR, toPort: .top12, startRGB: rgbSolar, endRGB: rgbHome)
                            drawStaticCardinal(.solarBattery, fromCenter: pSolar, fromR: nodeR, fromPort: .left9, toCenter: pBat, toR: nodeR, toPort: .top12, startRGB: rgbSolar, endRGB: rgbBatChg)
                            drawStaticCardinal(.solarGrid, fromCenter: pSolar, fromR: nodeR, fromPort: .right3, toCenter: pGrid, toR: nodeR, toPort: .top12, startRGB: rgbSolar, endRGB: rgbGridExp)
                            drawStaticCardinal(.batteryHome, fromCenter: pBat, fromR: nodeR, fromPort: .right3, toCenter: pHome, toR: homeR, toPort: .left9, startRGB: rgbBatDis, endRGB: rgbHome)
                            drawStaticCardinal(.gridHome, fromCenter: pGrid, fromR: nodeR, fromPort: .left9, toCenter: pHome, toR: homeR, toPort: .right3, startRGB: rgbGridImp, endRGB: rgbHome)
                            let gSix = portPoint(pGrid, radius: nodeR, port: .bottom6)
                            let bSix = portPoint(pBat, radius: nodeR, port: .bottom6)
                            let archDipY = min(h - 8, gSix.y + nodeR * 1.45)
                            if flows.gridToBattery > 0.05 || anim.hasVisibleState(.gridBattery) {
                                drawStaticConduit(.gridBattery, from: gSix, to: bSix, c1: CGPoint(x: gSix.x, y: archDipY), c2: CGPoint(x: bSix.x, y: archDipY), startRGB: rgbGridImp, endRGB: rgbBatChg, drawDormantGuide: false)
                            }
                            if flows.batteryToGrid > 0.05 || anim.hasVisibleState(.batteryGrid) {
                                drawStaticConduit(.batteryGrid, from: bSix, to: gSix, c1: CGPoint(x: bSix.x, y: archDipY), c2: CGPoint(x: gSix.x, y: archDipY), startRGB: rgbBatDis, endRGB: rgbGridExp, drawDormantGuide: false)
                            }
                            if showEv {
                                drawStaticCardinal(.homeEv, fromCenter: pHome, fromR: homeR, fromPort: .bottom6, toCenter: pEv, toR: nodeR, toPort: .top12, startRGB: rgbHome, endRGB: rgbEv)
                            }
                        }

                    // Orbital nodes anchored at exact conduit endpoints
                    energyNode(
                        symbol: "sun.max.fill",
                        tint: Color(hex: 0xF2AE30),
                        value: formatKw(solar),
                        label: "SOLAR",
                        ringProgress: nil,
                        diameter: nodeR * 2
                    )
                    .position(pSolar)

                    energyNode(
                        symbol: bat > 0.08 ? "bolt.batteryblock.fill" : "battery.75percent",
                        tint: bat < -0.08 ? Color(hex: 0x2BC4B2) : Color(hex: 0x2FD494),
                        value: energy.soc.map { "\(Int($0.rounded()))%" } ?? formatKw(bat),
                        label: bat > 0.08 ? "+\(formatKw(bat))" : (bat < -0.08 ? "-\(formatKw(bat))" : "BATTERY"),
                        ringProgress: energy.soc.map { min(max($0 / 100.0, 0.02), 1.0) },
                        diameter: nodeR * 2
                    )
                    .position(pBat)

                    energyNode(
                        symbol: "house.fill",
                        tint: Color(hex: 0x649EFF),
                        value: formatKw(load),
                        label: "HOME LOAD",
                        ringProgress: nil,
                        diameter: homeR * 2
                    )
                    .position(pHome)

                    energyNode(
                        symbol: "powerplug.fill",
                        tint: exp > 0.08 ? Color(hex: 0x9387F7) : Color(hex: 0x4DB6F2),
                        value: exp > 0.05 ? formatKw(exp) : formatKw(imp),
                        label: exp > 0.05 ? "EXPORT" : (imp > 0.05 ? "IMPORT" : "GRID IDLE"),
                        ringProgress: nil,
                        diameter: nodeR * 2
                    )
                    .position(pGrid)

                    if showEv {
                        energyNode(
                            symbol: "bolt.car.fill",
                            tint: HouseMotion.evRose,
                            value: formatKw(flows.homeToEv),
                            label: "EV",
                            ringProgress: nil,
                            diameter: nodeR * 2
                        )
                        .position(pEv)
                    }
                }
            }
        }

        private func energyNode(
            symbol: String,
            tint: Color,
            value: String,
            label: String,
            ringProgress: Double?,
            diameter: CGFloat
        ) -> some View {
            ZStack {
                Circle()
                    .fill(Color(hex: 0x0B1322).opacity(0.94))
                Circle()
                    .strokeBorder(tint.opacity(0.36), lineWidth: 1.5)
                if let ringProgress {
                    Circle()
                        .trim(from: 0, to: ringProgress)
                        .stroke(tint, style: StrokeStyle(lineWidth: 3.2, lineCap: .round))
                        .rotationEffect(.degrees(-90))
                        .padding(3)
                }
                VStack(spacing: 2) {
                    Image(systemName: symbol)
                        .font(.system(size: diameter > 96 ? 17 : 13, weight: .semibold))
                        .foregroundStyle(tint)
                    Text(value)
                        .font(.system(size: diameter > 96 ? 16 : 13, weight: .semibold, design: .rounded))
                        .monospacedDigit()
                        .foregroundStyle(.white)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                    Text(label)
                        .font(.system(size: 8.5, weight: .bold))
                        .foregroundStyle(tint.opacity(0.88))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                }
                .padding(5)
            }
            .frame(width: diameter, height: diameter)
            .shadow(color: tint.opacity(0.22), radius: 14)
        }
    }

    private struct AmbientEnergyCanvas: View {
        let energy: EnergySnapshot
        var isStill: Bool = false

        var body: some View {
            if isStill {
                drawAura(tSec: 0.0)
            } else {
                TimelineView(.animation(minimumInterval: 1.0 / 20.0)) { ctx in
                    drawAura(tSec: ctx.date.timeIntervalSinceReferenceDate)
                }
            }
        }

        private func drawAura(tSec: Double) -> some View {
            let solar = max(energy.solarKw ?? 0, 0)
            let exp = max(energy.exportKw ?? 0, 0)
            let auraTint: Color = solar > 0.35
                ? Color(hex: 0xF2AE30)
                : (exp > 0.15 ? Color(hex: 0x9387F7) : Color(hex: 0x2FD494))
            return Canvas { graphics, size in
                let center = CGPoint(
                    x: size.width * (0.5 + 0.16 * sin(tSec * 0.08)),
                    y: size.height * (0.42 + 0.08 * cos(tSec * 0.06))
                )
                graphics.fill(
                    Path(CGRect(origin: .zero, size: size)),
                    with: .radialGradient(
                        Gradient(colors: [auraTint.opacity(0.18), Color(hex: 0x050A14).opacity(0.4), Color.black]),
                        center: center,
                        startRadius: 12,
                        endRadius: max(size.width, size.height) * 0.72
                    )
                )
            }
        }
    }

    // MARK: - J2000 Astronomical Night Sky Canvas

    private struct NightSkyCanvas: View {
        let now: Date
        let latDeg: Double
        let lonDeg: Double
        let sunriseProgress: Double
        var isStill: Bool = false

        var body: some View {
            if isStill {
                drawSky(tSec: 0.0)
            } else {
                TimelineView(.animation(minimumInterval: 1.0 / 20.0)) { ctx in
                    drawSky(tSec: ctx.date.timeIntervalSinceReferenceDate)
                }
            }
        }

        private func drawSky(tSec: Double) -> some View {
            let jd = NightSkyEngine.julianDate(epochSec: now.timeIntervalSince1970)
            let lstDeg = NightSkyEngine.localSiderealDegrees(jd: jd, lonDeg: lonDeg)
            let moonEph = NightSkyEngine.moonPosition(jd: jd)
            let planetsEph = NightSkyEngine.planetPositions(jd: jd)

            return Canvas { graphics, size in
                let cx = size.width * 0.5
                let cy = size.height * 0.56
                let skyR = max(64.0, min(size.width, size.height) * 0.46)

                // Subtle midnight nebula / aurora wash
                let nebulaCenter = CGPoint(
                    x: size.width * (0.5 + 0.14 * sin(tSec * 0.04)),
                    y: size.height * (0.32 + 0.06 * cos(tSec * 0.03))
                )
                let nebulaRadius = max(size.width, size.height) * 0.65
                let nebulaColors: [Color] = sunriseProgress > 0.02
                    ? [
                        Color(hex: 0xF2AE30).opacity(0.18 + sunriseProgress * 0.45),
                        Color(hex: 0x7C2D12).opacity(0.10 + sunriseProgress * 0.25),
                        Color.clear,
                    ]
                    : [
                        Color(hex: 0x1E3A8A).opacity(0.16),
                        Color(hex: 0x312E81).opacity(0.08),
                        Color.clear,
                    ]
                graphics.fill(
                    Path(CGRect(origin: .zero, size: size)),
                    with: .radialGradient(
                        Gradient(colors: nebulaColors),
                        center: nebulaCenter,
                        startRadius: 10,
                        endRadius: nebulaRadius
                    )
                )

                let starVisibility = max(0.0, 1.0 - sunriseProgress * 1.1)
                guard starVisibility > 0.02 else { return }

                // Galactic plane glow
                for patch in NightSkyEngine.milkyWayEquator {
                    let hz = NightSkyEngine.equatorialToHorizontal(raHours: patch.raHours, decDeg: patch.decDeg, lstDeg: lstDeg, latDeg: latDeg)
                    guard hz.altDeg > 0.0 else { continue }
                    let pt = NightSkyEngine.projectLookingUp(altDeg: hz.altDeg, azDeg: hz.azDeg, cx: cx, cy: cy, skyR: skyR)
                    let r = skyR * 0.16
                    let rect = CGRect(x: pt.x - r, y: pt.y - r, width: r * 2, height: r * 2)
                    graphics.fill(Path(ellipseIn: rect), with: .color(Color(hex: 0x3B82F6).opacity(Double(patch.intensity) * 0.035 * starVisibility)))
                }

                // Background sphere field stars
                for (i, dot) in NightSkyEngine.backgroundSphereStars.enumerated() {
                    let hz = NightSkyEngine.equatorialToHorizontal(raHours: dot.raHours, decDeg: dot.decDeg, lstDeg: lstDeg, latDeg: latDeg)
                    guard hz.altDeg > 0.5 else { continue }
                    let pt = NightSkyEngine.projectLookingUp(altDeg: hz.altDeg, azDeg: hz.azDeg, cx: cx, cy: cy, skyR: skyR)
                    let r = max(0.55, 1.6 - Double(dot.mag) * 0.18)
                    let twinkle = isStill ? 0.85 : (0.45 + 0.55 * (0.5 + 0.5 * sin(tSec * 0.8 + Double(i) * 0.7)))
                    graphics.fill(
                        Path(ellipseIn: CGRect(x: pt.x - r, y: pt.y - r, width: r * 2, height: r * 2)),
                        with: .color(Color.white.opacity(0.32 * twinkle * starVisibility))
                    )
                }

                // Constellation lines
                var projectedByName: [String: (CGPoint, NightSkyEngine.CatalogStar)] = [:]
                for star in NightSkyEngine.brightStars {
                    let hz = NightSkyEngine.equatorialToHorizontal(raHours: star.raHours, decDeg: star.decDeg, lstDeg: lstDeg, latDeg: latDeg)
                    guard hz.altDeg > 0.5 else { continue }
                    let pt = NightSkyEngine.projectLookingUp(altDeg: hz.altDeg, azDeg: hz.azDeg, cx: cx, cy: cy, skyR: skyR)
                    projectedByName[star.name] = (CGPoint(x: pt.x, y: pt.y), star)
                }
                for (a, b) in NightSkyEngine.constellationEdges {
                    guard let pa = projectedByName[a]?.0, let pb = projectedByName[b]?.0 else { continue }
                    var line = Path()
                    line.move(to: pa)
                    line.addLine(to: pb)
                    graphics.stroke(line, with: .color(Color(hex: 0x93C5FD).opacity(0.18 * starVisibility)), lineWidth: 0.9)
                }

                // J2000 bright stars
                for (idx, star) in NightSkyEngine.brightStars.enumerated() {
                    guard let (pt, _) = projectedByName[star.name] else { continue }
                    let r = max(0.9, min(2.8, 2.3 - Double(star.mag) * 0.35))
                    let twinkle = isStill ? 0.9 : (0.55 + 0.45 * (0.5 + 0.5 * sin(tSec * 1.1 + Double(idx) * 1.3)))
                    let col = Color(hex: star.tintHex).opacity(0.88 * twinkle * starVisibility)
                    graphics.fill(Path(ellipseIn: CGRect(x: pt.x - r, y: pt.y - r, width: r * 2, height: r * 2)), with: .color(col))
                }

                // Planets above the horizon
                for planet in planetsEph {
                    let hz = NightSkyEngine.equatorialToHorizontal(raHours: planet.raHours, decDeg: planet.decDeg, lstDeg: lstDeg, latDeg: latDeg)
                    guard hz.altDeg > 0.5 else { continue }
                    let pt = NightSkyEngine.projectLookingUp(altDeg: hz.altDeg, azDeg: hz.azDeg, cx: cx, cy: cy, skyR: skyR)
                    let r = max(1.8, min(3.4, 2.7 - Double(planet.mag) * 0.22))
                    let col = Color(hex: planet.tintHex).opacity(0.95 * starVisibility)
                    graphics.fill(Path(ellipseIn: CGRect(x: pt.x - r, y: pt.y - r, width: r * 2, height: r * 2)), with: .color(col))
                }

                // Moon phase disc above the horizon
                let moonHz = NightSkyEngine.equatorialToHorizontal(raHours: moonEph.raHours, decDeg: moonEph.decDeg, lstDeg: lstDeg, latDeg: latDeg)
                if moonHz.altDeg > 0.5 {
                    let mp = NightSkyEngine.projectLookingUp(altDeg: moonHz.altDeg, azDeg: moonHz.azDeg, cx: cx, cy: cy, skyR: skyR)
                    let mr = 7.0
                    let moonRect = CGRect(x: mp.x - mr, y: mp.y - mr, width: mr * 2, height: mr * 2)
                    graphics.fill(Path(ellipseIn: moonRect), with: .color(Color(hex: 0xFEF3C7).opacity(0.85 * starVisibility)))
                    if moonEph.phase < 0.45 || moonEph.phase > 0.55 {
                        let offset = (moonEph.phase < 0.5 ? -mr * 0.75 : mr * 0.75)
                        let shadowRect = CGRect(x: mp.x - mr + offset, y: mp.y - mr * 0.95, width: mr * 1.9, height: mr * 1.9)
                        graphics.fill(Path(ellipseIn: shadowRect), with: .color(Color(hex: 0x050A14).opacity(0.88 * starVisibility)))
                    }
                }
            }
        }
    }
}

private extension DateFormatter {
    static let ambientTimeFormatter: DateFormatter = {
        let df = DateFormatter()
        df.dateFormat = "HH:mm"
        return df
    }()
    static let ambientDateFormatter: DateFormatter = {
        let df = DateFormatter()
        df.dateFormat = "EEEE, d MMMM"
        return df
    }()
}

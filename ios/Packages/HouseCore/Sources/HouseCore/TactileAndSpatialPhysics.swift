import Foundation

// MARK: - Ambient Optics Engine (Cross-Platform)

public enum AmbientOpticsEngine {
    public struct SurfaceRimSpec: Equatable, Sendable {
        public var tintRgbHex: UInt32
        public var alpha: Double
        public var lightAngleDeg: Double

        public init(tintRgbHex: UInt32 = 0xFFFFFFFF, alpha: Double = 0, lightAngleDeg: Double = 315) {
            self.tintRgbHex = tintRgbHex
            self.alpha = alpha
            self.lightAngleDeg = lightAngleDeg
        }
    }

    private static func blendRgb(_ a: UInt32, _ b: UInt32, t: Double) -> UInt32 {
        let f = min(max(t, 0.0), 1.0)
        let ar = Double((a >> 16) & 0xFF)
        let ag = Double((a >> 8) & 0xFF)
        let ab = Double(a & 0xFF)
        let br = Double((b >> 16) & 0xFF)
        let bg = Double((b >> 8) & 0xFF)
        let bb = Double(b & 0xFF)
        let r = UInt32(min(max((ar + (br - ar) * f).rounded(), 0), 255))
        let g = UInt32(min(max((ag + (bg - ag) * f).rounded(), 0), 255))
        let bl = UInt32(min(max((ab + (bb - ab) * f).rounded(), 0), 255))
        return 0xFF000000 | (r << 16) | (g << 8) | bl
    }

    public static func computeSurfaceRimTint(
        sunElevationDeg: Double,
        sunAzimuthDeg: Double,
        avgRoomKelvin: Int?,
        isDark: Bool,
        enabled: Bool,
        isStill: Bool
    ) -> SurfaceRimSpec {
        guard enabled else { return SurfaceRimSpec(alpha: 0) }
        let safeElev = sunElevationDeg.isFinite ? sunElevationDeg : 18.0
        let safeAz = sunAzimuthDeg.isFinite ? (sunAzimuthDeg.truncatingRemainder(dividingBy: 360.0) + 360.0).truncatingRemainder(dividingBy: 360.0) : 315.0
        let sunTint: UInt32
        if safeElev < -2.0 {
            sunTint = 0xFF6B84C4
        } else if safeElev <= 14.0 {
            sunTint = 0xFFF5B971
        } else {
            sunTint = 0xFFDAE8FF
        }
        let finalTint: UInt32
        if let kelvin = avgRoomKelvin {
            let roomTint: UInt32
            if kelvin <= 3000 {
                roomTint = 0xFFF2BE7E
            } else if kelvin >= 4500 {
                roomTint = 0xFFE4EEFF
            } else {
                roomTint = 0xFFF5DFC0
            }
            finalTint = blendRgb(sunTint, roomTint, t: 0.45)
        } else {
            finalTint = 0xFF000000 | (sunTint & 0x00FFFFFF)
        }
        let alpha: Double
        if isDark && isStill {
            alpha = 0.08
        } else if isDark {
            alpha = 0.11
        } else if isStill {
            alpha = 0.07
        } else {
            alpha = 0.09
        }
        return SurfaceRimSpec(tintRgbHex: finalTint, alpha: alpha, lightAngleDeg: safeAz)
    }
}

// MARK: - Approach & Bloom Engine (Cross-Platform)

public enum ApproachBloomEngine {
    public enum ApproachTier: String, Equatable, Sendable {
        case farGallery
        case nearBloom
        case fullConsole
    }

    public struct BloomQuickAction: Equatable, Sendable, Identifiable {
        public var id: String
        public var icon: String
        public var label: String
        public var detail: String

        public init(id: String, icon: String, label: String, detail: String = "") {
            self.id = id
            self.icon = icon
            self.label = label
            self.detail = detail
        }
    }

    public static func evaluateTier(
        hasMotion: Bool,
        hasFace: Bool,
        faceConfidence: Double,
        bleNearestRssiDbm: Int?,
        lastApproachAgoMs: Int64,
        ambientActive: Bool,
        holdDurationMs: Int64 = 18_000
    ) -> ApproachTier {
        guard ambientActive else { return .fullConsole }
        let withinHold = lastApproachAgoMs >= 0 && lastApproachAgoMs <= holdDurationMs
        let strongFace = hasFace && faceConfidence >= 0.45
        let nearBle = (bleNearestRssiDbm ?? -999) >= -68
        return (withinHold && (strongFace || nearBle || hasMotion)) ? .nearBloom : .farGallery
    }

    public static func selectPersonalControls(
        personName: String?,
        areaName: String?,
        lightsOnInRoom: Int,
        tempC: Double?,
        playingMediaTitle: String?,
        frontDoorLocked: Bool?
    ) -> [BloomQuickAction] {
        var out: [BloomQuickAction] = []
        let trimmedArea = areaName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let roomLabel = trimmedArea.isEmpty ? "Room" : trimmedArea
        out.append(BloomQuickAction(
            id: "lights",
            icon: lightsOnInRoom > 0 ? "lightbulb.fill" : "lightbulb",
            label: lightsOnInRoom > 0 ? "\(roomLabel) Off" : "\(roomLabel) On",
            detail: lightsOnInRoom > 0 ? "\(lightsOnInRoom) on" : "All off"
        ))
        if let media = playingMediaTitle?.trimmingCharacters(in: .whitespacesAndNewlines), !media.isEmpty {
            out.append(BloomQuickAction(id: "media", icon: "pause.fill", label: "Pause Media", detail: String(media.prefix(20))))
        } else if let temp = tempC, temp.isFinite {
            out.append(BloomQuickAction(id: "climate", icon: "thermometer", label: "\(Int(temp.rounded()))°C", detail: roomLabel))
        } else if let locked = frontDoorLocked {
            out.append(BloomQuickAction(id: "lock", icon: locked ? "lock.fill" : "lock.open.fill", label: locked ? "Locked" : "Unlocked", detail: "Front door"))
        }
        let who = personName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        out.append(BloomQuickAction(id: "open_console", icon: "rectangle.grid.2x2", label: "Full Console", detail: who))
        return Array(out.prefix(3))
    }
}

// MARK: - Domino Light Wave Planner (Cross-Platform)

public enum DominoLightWavePlanner {
    public struct RoomNode: Equatable, Sendable {
        public var areaId: String
        public var centerX: Double
        public var centerY: Double
        public var lightEntityIds: [String]

        public init(areaId: String, centerX: Double, centerY: Double, lightEntityIds: [String]) {
            self.areaId = areaId
            self.centerX = centerX
            self.centerY = centerY
            self.lightEntityIds = lightEntityIds
        }
    }

    public struct WaveStep: Equatable, Sendable {
        public var areaId: String
        public var entityIds: [String]
        public var delayMs: Int64
        public var distanceMeters: Double

        public init(areaId: String, entityIds: [String], delayMs: Int64, distanceMeters: Double) {
            self.areaId = areaId
            self.entityIds = entityIds
            self.delayMs = delayMs
            self.distanceMeters = distanceMeters
        }
    }

    public static func planDominoWave(
        originX: Double,
        originY: Double,
        rooms: [RoomNode],
        floorSpanMeters: Double = 14.0,
        msPerMeter: Int64 = 140,
        maxDelayMs: Int64 = 1_600,
        isStill: Bool = false
    ) -> [WaveStep] {
        let span = min(max(floorSpanMeters, 4.0), 40.0)
        return rooms
            .filter { !$0.lightEntityIds.isEmpty }
            .map { room in
                let distM = hypot(room.centerX - originX, room.centerY - originY) * span
                let rawDelay = Int64((distM * Double(msPerMeter)).rounded())
                let delay = isStill ? 0 : min(max(rawDelay, 0), maxDelayMs)
                return WaveStep(areaId: room.areaId, entityIds: room.lightEntityIds, delayMs: delay, distanceMeters: distM)
            }
            .sorted { lhs, rhs in
                if lhs.delayMs != rhs.delayMs { return lhs.delayMs < rhs.delayMs }
                return lhs.areaId < rhs.areaId
            }
    }
}

// MARK: - Rotary Dial, Blind Pull & Deadbolt Throw Physics (Cross-Platform)

public enum RotaryDialPhysics {
    public static func angleDegToValue(
        dx: Double,
        dy: Double,
        min: Double,
        max: Double,
        step: Double,
        startAngleDeg: Double = 135.0,
        sweepDeg: Double = 270.0,
        deadzoneRadiusPx: Double = 18.0
    ) -> Double? {
        guard dx.isFinite, dy.isFinite, hypot(dx, dy) >= deadzoneRadiusPx else { return nil }
        let lo = Swift.min(min, max)
        let hi = Swift.max(min, max)
        let span = hi - lo
        guard span.isFinite, span > 1e-6 else { return lo }
        let safeStep = (step.isFinite && step > 0.0) ? step : 0.5
        let rawDeg = (atan2(dy, dx) * 180.0 / .pi + 360.0).truncatingRemainder(dividingBy: 360.0)
        let rel = (rawDeg - startAngleDeg + 360.0).truncatingRemainder(dividingBy: 360.0)
        let frac: Double
        if rel <= sweepDeg {
            frac = Swift.min(Swift.max(rel / sweepDeg, 0.0), 1.0)
        } else {
            let gapHalf = (360.0 - sweepDeg) / 2.0
            frac = rel < sweepDeg + gapHalf ? 1.0 : 0.0
        }
        let rawVal = lo + frac * span
        let quantized = lo + ((rawVal - lo) / safeStep).rounded() * safeStep
        return Swift.min(Swift.max(quantized, lo), hi)
    }

    public static func crossedDetent(prevVal: Double, nextVal: Double, step: Double) -> Bool {
        guard prevVal.isFinite, nextVal.isFinite, step.isFinite, step > 0.0 else { return false }
        return (prevVal / step).rounded() != (nextVal / step).rounded()
    }

    public static func computeFlingTarget(
        currentVal: Double,
        angularVelocityDegPerSec: Double,
        min: Double,
        max: Double,
        step: Double
    ) -> Double {
        let lo = Swift.min(min, max)
        let hi = Swift.max(min, max)
        let safeCur = currentVal.isFinite ? Swift.min(Swift.max(currentVal, lo), hi) : lo
        guard angularVelocityDegPerSec.isFinite, step.isFinite, step > 0.0 else { return safeCur }
        let absVel = abs(angularVelocityDegPerSec)
        let detents: Int
        if absVel < 180.0 {
            detents = 0
        } else if absVel < 420.0 {
            detents = 1
        } else if absVel < 760.0 {
            detents = 2
        } else {
            detents = 3
        }
        guard detents > 0 else { return safeCur }
        let dir = angularVelocityDegPerSec > 0.0 ? 1.0 : -1.0
        let target = safeCur + dir * Double(detents) * step
        let quantized = lo + ((target - lo) / step).rounded() * step
        return Swift.min(Swift.max(quantized, lo), hi)
    }

    public static func rubberBandOvershootDeg(_ overshootDeg: Double) -> Double {
        guard overshootDeg.isFinite, overshootDeg != 0.0 else { return 0.0 }
        let sign = overshootDeg > 0.0 ? 1.0 : -1.0
        let mag = abs(overshootDeg)
        return sign * Swift.min(Swift.max(8.0 * (1.0 - exp(-mag / 24.0)), 0.0), 8.0)
    }

    public static func pitchScaleForStep(delta: Double, velocityDegPerSec: Double) -> Double {
        let dirBias: Double = (!delta.isFinite || delta == 0.0) ? 0.0 : (delta > 0.0 ? 0.04 : -0.04)
        let velBias = velocityDegPerSec.isFinite ? Swift.min(abs(velocityDegPerSec) / 900.0, 1.0) * 0.08 : 0.0
        let signedVel = delta < 0.0 ? -velBias : velBias
        return Swift.min(Swift.max(1.0 + dirBias + signedVel, 0.88), 1.12)
    }
}

public enum DirectBlindPullPhysics {
    public static func verticalDragToPositionPct(
        startPct: Int,
        deltaYPx: Double,
        trackHeightPx: Double
    ) -> Int {
        let safeTrack = (trackHeightPx.isFinite && trackHeightPx > 1.0) ? trackHeightPx : 120.0
        let deltaPct = (-deltaYPx / safeTrack) * 100.0
        let clampedStart = Swift.min(Swift.max(startPct, 0), 100)
        return Swift.min(Swift.max(Int((Double(clampedStart) + deltaPct).rounded()), 0), 100)
    }

    public static func slatTiltAngleDeg(dragVelocityYPxPerSec: Double, openFrac: Double) -> Double {
        guard dragVelocityYPxPerSec.isFinite, openFrac.isFinite else { return 0.0 }
        let closedWeight = Swift.min(Swift.max(1.0 - Swift.min(Swift.max(openFrac, 0.0), 1.0), 0.15), 1.0)
        let norm = Swift.min(Swift.max(dragVelocityYPxPerSec / 1400.0, -1.0), 1.0)
        return Swift.min(Swift.max(norm * 28.0 * closedWeight, -28.0), 28.0)
    }
}

public enum DeadboltThrowPhysics {
    public static func throwProgress(
        dragPx: Double,
        trackWidthPx: Double,
        currentlyLocked: Bool
    ) -> Double {
        guard dragPx.isFinite, trackWidthPx.isFinite, trackWidthPx > 1.0 else { return 0.0 }
        let directional = currentlyLocked ? dragPx : -dragPx
        return Swift.min(Swift.max(directional / trackWidthPx, 0.0), 1.0)
    }

    public static func applyMagneticResistance(_ rawProgress: Double) -> Double {
        guard rawProgress.isFinite else { return 0.0 }
        let p = Swift.min(Swift.max(rawProgress, 0.0), 1.0)
        if p < 0.72 {
            return p * 0.96
        } else if p < 0.82 {
            let catchT = (p - 0.72) / 0.10
            return 0.6912 + catchT * 0.1288
        } else {
            let snapT = Swift.min(Swift.max((p - 0.82) / 0.18, 0.0), 1.0)
            return Swift.min(Swift.max(0.82 + (1.0 - (1.0 - snapT) * (1.0 - snapT)) * 0.18, 0.0), 1.0)
        }
    }

    public static func crossedMidDetent(prevProgress: Double, nextProgress: Double, mid: Double = 0.50) -> Bool {
        guard prevProgress.isFinite, nextProgress.isFinite else { return false }
        return (prevProgress < mid && nextProgress >= mid) || (prevProgress > mid && nextProgress <= mid)
    }

    public static func didCompleteThrow(_ progress: Double, threshold: Double = 0.82) -> Bool {
        progress.isFinite && progress >= threshold
    }
}

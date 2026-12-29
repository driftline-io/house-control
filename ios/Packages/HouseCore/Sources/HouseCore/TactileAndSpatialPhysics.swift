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

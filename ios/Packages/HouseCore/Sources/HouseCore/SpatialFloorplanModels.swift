import Foundation

public enum FloorplanLayoutEngine {
    public enum FloorplanOverlay: String, CaseIterable, Identifiable, Sendable {
        case standard = "Rooms"
        case thermal = "Thermal"
        case power = "Power"
        case presence = "Presence"

        public var id: String { rawValue }
    }

    public enum RoomArchetype: String, Sendable, Equatable {
        case living, kitchen, bedroom, study, bathroom, garage, outdoors, hallway, utility
    }

    public enum WallEdge: String, Sendable, Equatable {
        case top, bottom, left, right
    }

    public struct DoorOpening: Equatable, Sendable {
        public var edge: WallEdge
        public var pos: Double
        public var swingInward: Bool
        public init(edge: WallEdge, pos: Double, swingInward: Bool = true) {
            self.edge = edge
            self.pos = pos
            self.swingInward = swingInward
        }
    }

    public struct WindowOpening: Equatable, Sendable {
        public var edge: WallEdge
        public var pos: Double
        public var span: Double
        public init(edge: WallEdge, pos: Double, span: Double = 0.42) {
            self.edge = edge
            self.pos = pos
            self.span = span
        }
    }

    public static func classifyRoomArchetype(_ name: String) -> RoomArchetype {
        let low = name.lowercased()
        if ["patio", "pool", "garden", "yard", "deck", "balcony", "courtyard", "alfresco", "outdoor"].contains(where: { low.contains($0) }) { return .outdoors }
        if ["garage", "carport", "shed", "workshop"].contains(where: { low.contains($0) }) { return .garage }
        if ["kitchen", "pantry", "scullery", "dining"].contains(where: { low.contains($0) }) { return .kitchen }
        if ["living", "lounge", "family", "rumpus", "media", "theatre", "great"].contains(where: { low.contains($0) }) { return .living }
        if ["bed", "master", "primary", "nursery", "kids", "guest", "suite"].contains(where: { low.contains($0) }) { return .bedroom }
        if ["study", "office", "desk", "library"].contains(where: { low.contains($0) }) { return .study }
        if ["bath", "ensuite", "toilet", "wc", "powder", "shower"].contains(where: { low.contains($0) }) { return .bathroom }
        if ["hall", "entry", "foyer", "corridor", "landing", "stairs"].contains(where: { low.contains($0) }) { return .hallway }
        if ["laundry", "utility", "mud"].contains(where: { low.contains($0) }) { return .utility }
        return .living
    }

    public struct RoomBlock: Equatable, Identifiable, Sendable {
        public var id: String { areaId }
        public var areaId: String
        public var name: String
        public var floorName: String
        public var floorLevel: Int
        public var x: Double
        public var y: Double
        public var w: Double
        public var h: Double
        public var lightsOn: Int
        public var lightsTotal: Int
        public var tempC: Double?
        public var watts: Double
        public var occupied: Bool
        public var badgeText: String
        public var heatFraction: Double
        public var archetype: RoomArchetype
        public var doors: [DoorOpening]
        public var windows: [WindowOpening]
    }

    public struct FloorLayout: Equatable, Identifiable, Sendable {
        public var id: String { floorName }
        public var floorName: String
        public var floorLevel: Int
        public var blocks: [RoomBlock]
    }

    private static func roomWeight(_ name: String) -> Double {
        let low = name.lowercased()
        if ["living", "lounge", "kitchen", "family", "great", "open", "dining", "patio", "alfresco"].contains(where: { low.contains($0) }) { return 2.1 }
        if ["master", "primary", "bedroom", "garage", "media", "theatre"].contains(where: { low.contains($0) }) { return 1.5 }
        if ["office", "study", "rumpus", "play"].contains(where: { low.contains($0) }) { return 1.25 }
        if ["bath", "ensuite", "wc", "toilet", "laundry", "hall", "entry", "foyer", "pantry"].contains(where: { low.contains($0) }) { return 0.85 }
        return 1.15
    }

    public static func buildFloorplans(
        summaries: [AreaSummary],
        config: AppConfig,
        entities: [String: Entity],
        areas: [Area],
        areaOf: [String: String],
        overlay: FloorplanOverlay = .standard,
        hoursAgo: Int = 0
    ) -> [FloorLayout] {
        guard !summaries.isEmpty else { return [] }
        let powerSnaps = SpatialLensEngine.evaluateAreas(lens: .power, config: config, entities: entities, areas: areas, areaOf: areaOf)
        let presenceSnaps = SpatialLensEngine.evaluateAreas(lens: .presence, config: config, entities: entities, areas: areas, areaOf: areaOf)

        let grouped = Dictionary(grouping: summaries) { $0.area.floor ?? "Main Floor" }
        let sortedFloors = grouped.sorted { lhs, rhs in
            let lRaw = lhs.value.map(\.area.floorLevel).min() ?? 99
            let rRaw = rhs.value.map(\.area.floorLevel).min() ?? 99
            let lLvl = lRaw < 0 ? 10_000 - lRaw : lRaw
            let rLvl = rRaw < 0 ? 10_000 - rRaw : rRaw
            return lLvl != rLvl ? lLvl < rLvl : lhs.key.lowercased() < rhs.key.lowercased()
        }

        let shiftRad = (Double(min(max(hoursAgo, 0), 24)) / 24.0) * 2.0 * .pi
        let tempOffset = hoursAgo == 0 ? 0.0 : -1.8 * cos(shiftRad)
        let actScale = hoursAgo == 0 ? 1.0 : min(max(0.5 + 0.5 * sin(shiftRad + 0.8), 0.15), 1.0)

        return sortedFloors.map { floorName, list in
            let lvl = list.map(\.area.floorLevel).min() ?? 99
            let sortedRooms = list.sorted { lhs, rhs in
                let lw = roomWeight(lhs.area.name)
                let rw = roomWeight(rhs.area.name)
                return lw != rw ? lw > rw : lhs.area.name.lowercased() < rhs.area.name.lowercased()
            }
            let rowCount = sortedRooms.count <= 2 ? 1 : (sortedRooms.count <= 6 ? 2 : 3)
            let chunkSize = max(1, (sortedRooms.count + rowCount - 1) / rowCount)
            var chunks: [[AreaSummary]] = []
            var idx = 0
            while idx < sortedRooms.count {
                let end = min(idx + chunkSize, sortedRooms.count)
                chunks.append(Array(sortedRooms[idx..<end]))
                idx = end
            }
            let totalWeight = max(0.1, chunks.reduce(0.0) { $0 + $1.reduce(0.0) { $0 + roomWeight($1.area.name) } })
            var blocks: [RoomBlock] = []
            var curY = 0.0

            for (rIdx, row) in chunks.enumerated() {
                let rw = max(0.1, row.reduce(0.0) { $0 + roomWeight($1.area.name) })
                let rowH = rIdx == chunks.count - 1 ? max(0.15, 1.0 - curY) : min(max(rw / totalWeight, 0.22), 0.72)
                var curX = 0.0
                for (cIdx, s) in row.enumerated() {
                    let aid = s.area.id
                    let ratio = roomWeight(s.area.name) / rw
                    let w = cIdx == row.count - 1 ? max(0.1, 1.0 - curX) : min(max(ratio, 0.14), 0.86)
                    let ps = powerSnaps[aid]
                    let prs = presenceSnaps[aid]
                    let simTemp = s.temp.map { $0 + tempOffset }
                    let baseW = ps?.watts ?? 0.0
                    let simWatts = hoursAgo == 0 ? baseW : baseW * actScale
                    let simOcc = hoursAgo == 0 ? (((prs?.tone ?? 0) != 0) || s.lightsOn > 0) : (s.lights > 0 && actScale > 0.62)

                    let badge: String
                    let heat: Double
                    switch overlay {
                    case .standard:
                        let parts = [s.lightsOn > 0 ? "\(s.lightsOn) on" : nil, simTemp.map { "\(Int($0.rounded()))°" }].compactMap { $0 }
                        let devCount = areaOf.values.filter { $0 == aid }.count
                        badge = parts.isEmpty ? "\(devCount) dev" : parts.joined(separator: " · ")
                        heat = s.lights > 0 ? min(max(Double(s.lightsOn) / Double(s.lights), 0), 1) : 0
                    case .thermal:
                        badge = simTemp.map { String(format: "%.1f°", $0) } ?? "—"
                        heat = simTemp.map { min(max(($0 - 16.0) / 16.0, 0), 1) } ?? 0.15
                    case .power:
                        badge = simWatts >= 1000 ? String(format: "%.1f kW", simWatts / 1000.0) : "\(Int(simWatts.rounded())) W"
                        heat = min(max(simWatts / 1500.0, 0), 1)
                    case .presence:
                        badge = simOcc ? "Active" : (prs?.badgeText ?? "Quiet")
                        heat = simOcc ? 0.9 : (prs?.intensity ?? 0.08)
                    }
                    blocks.append(RoomBlock(
                        areaId: aid,
                        name: s.area.name,
                        floorName: floorName,
                        floorLevel: lvl,
                        x: curX,
                        y: curY,
                        w: w,
                        h: rowH,
                        lightsOn: s.lightsOn,
                        lightsTotal: s.lights,
                        tempC: simTemp,
                        watts: simWatts,
                        occupied: simOcc,
                        badgeText: badge,
                        heatFraction: heat,
                        archetype: classifyRoomArchetype(s.area.name),
                        doors: [],
                        windows: []
                    ))
                    curX += w
                }
                curY += rowH
            }
            return FloorLayout(floorName: floorName, floorLevel: lvl, blocks: withArchitecturalOpenings(blocks))
        }
    }

    private static func withArchitecturalOpenings(_ blocks: [RoomBlock]) -> [RoomBlock] {
        guard !blocks.isEmpty else { return blocks }
        let eps = 0.02
        return blocks.enumerated().map { idx, r in
            var copy = r
            var doors: [DoorOpening] = []
            var windows: [WindowOpening] = []
            if r.archetype != .garage && r.archetype != .outdoors {
                if r.y <= eps { windows.append(WindowOpening(edge: .top, pos: 0.5, span: 0.42)) }
                else if r.y + r.h >= 1.0 - eps { windows.append(WindowOpening(edge: .bottom, pos: 0.5, span: 0.42)) }
                else if r.x <= eps { windows.append(WindowOpening(edge: .left, pos: 0.5, span: 0.42)) }
                else if r.x + r.w >= 1.0 - eps { windows.append(WindowOpening(edge: .right, pos: 0.5, span: 0.42)) }
            }
            for j in blocks.indices where j != idx {
                let n = blocks[j]
                if r.archetype == .outdoors || n.archetype == .outdoors { continue }
                if abs((r.y + r.h) - n.y) < eps {
                    let ox0 = max(r.x, n.x)
                    let ox1 = min(r.x + r.w, n.x + n.w)
                    if ox1 - ox0 > 0.14 {
                        let mid = min(max(((ox0 + ox1) * 0.5 - r.x) / r.w, 0.2), 0.8)
                        doors.append(DoorOpening(edge: .bottom, pos: mid, swingInward: true))
                    }
                }
                if abs((r.x + r.w) - n.x) < eps {
                    let oy0 = max(r.y, n.y)
                    let oy1 = min(r.y + r.h, n.y + n.h)
                    if oy1 - oy0 > 0.14 {
                        let mid = min(max(((oy0 + oy1) * 0.5 - r.y) / r.h, 0.2), 0.8)
                        doors.append(DoorOpening(edge: .right, pos: mid, swingInward: true))
                    }
                }
            }
            copy.doors = Array(doors.prefix(2))
            copy.windows = Array(windows.prefix(1))
            return copy
        }
    }
}

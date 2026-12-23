import SwiftUI
import UniformTypeIdentifiers
import HouseCore

/// Local persistent store for user-uploaded floorplan images & interactive room pins on iOS.
private enum FloorplanUploadStore {
    static func safeKey(_ floorName: String) -> String {
        let cleaned = floorName.lowercased().replacingOccurrences(of: "[^a-z0-9]+", with: "_", options: .regularExpression)
        let trimmed = cleaned.trimmingCharacters(in: CharacterSet(charactersIn: "_"))
        return trimmed.isEmpty ? "main" : trimmed
    }

    static func imageURL(for floorName: String) -> URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
            .appendingPathComponent("floorplans", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("\(safeKey(floorName)).png")
    }

    static func loadImage(for floorName: String) -> UIImage? {
        let url = imageURL(for: floorName)
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        return UIImage(contentsOfFile: url.path)
    }

    static func saveImageData(_ data: Data, for floorName: String) -> Bool {
        guard let image = UIImage(data: data) else { return false }
        let maxSide: CGFloat = 1800
        let scale = min(1.0, maxSide / max(image.size.width, image.size.height))
        let targetSize = CGSize(width: image.size.width * scale, height: image.size.height * scale)
        let renderer = UIGraphicsImageRenderer(size: targetSize)
        let resized = renderer.image { _ in image.draw(in: CGRect(origin: .zero, size: targetSize)) }
        guard let png = resized.pngData() else { return false }
        do {
            try png.write(to: imageURL(for: floorName), options: .atomic)
            return true
        } catch {
            return false
        }
    }

    static func clearFloor(_ floorName: String) {
        try? FileManager.default.removeItem(at: imageURL(for: floorName))
    }

    static func getPin(areaId: String) -> (x: Double, y: Double)? {
        guard let raw = UserDefaults.standard.string(forKey: "floorplan_pin_\(areaId)") else { return nil }
        let parts = raw.split(separator: ",")
        guard parts.count == 2, let x = Double(parts[0]), let y = Double(parts[1]) else { return nil }
        return (min(max(x, 0.05), 0.95), min(max(y, 0.05), 0.95))
    }

    static func setPin(areaId: String, x: Double, y: Double) {
        let cx = min(max(x, 0.05), 0.95)
        let cy = min(max(y, 0.05), 0.95)
        UserDefaults.standard.set("\(cx),\(cy)", forKey: "floorplan_pin_\(areaId)")
    }
}

struct SpatialFloorplanView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    @State private var overlay: FloorplanLayoutEngine.FloorplanOverlay = .standard
    @State private var hoursAgo: Int = 0
    @State private var uploadRevision: Int = 0
    @State private var pendingUploadFloor: String? = nil
    @State private var showImporter = false
    @State private var editingFloorName: String? = nil
    @State private var selectedPinAreaId: String? = nil

    private var layouts: [FloorplanLayoutEngine.FloorLayout] {
        FloorplanLayoutEngine.buildFloorplans(
            summaries: app.areaSummaries,
            config: app.config,
            entities: app.visibleEntities,
            areas: app.visibleAreas,
            areaOf: app.haState.areaOf,
            overlay: overlay,
            hoursAgo: hoursAgo
        )
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            // Unified Instrument Bar
            VStack(alignment: .leading, spacing: 10) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 3) {
                        ForEach(FloorplanLayoutEngine.FloorplanOverlay.allCases) { mode in
                            let sel = overlay == mode
                            Button {
                                Haptics.selection()
                                overlay = mode
                            } label: {
                                HStack(spacing: 5) {
                                    if sel {
                                        Circle().fill(colorFor(mode)).frame(width: 6, height: 6)
                                    }
                                    Text(mode.rawValue)
                                        .font(WcFont.semiBold(12))
                                        .foregroundStyle(sel ? t.ink : t.inkMuted)
                                }
                                .padding(.horizontal, 11)
                                .padding(.vertical, 6)
                                .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(sel ? t.surface : .clear))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(3)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                }

                HStack(spacing: 10) {
                    Text(hoursAgo == 0 ? "LIVE" : "\(hoursAgo)H AGO")
                        .font(WcFont.micro)
                        .foregroundStyle(hoursAgo == 0 ? t.accent : t.amber)
                    Slider(
                        value: Binding(
                            get: { Double(24 - hoursAgo) },
                            set: { hoursAgo = min(max(24 - Int($0.rounded()), 0), 24) }
                        ),
                        in: 0...24,
                        step: 1
                    )
                    .tint(t.accent)
                    if hoursAgo != 0 {
                        Button("Now") { hoursAgo = 0 }
                            .font(WcFont.micro)
                            .foregroundStyle(t.accent)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(RoundedRectangle(cornerRadius: 6, style: .continuous).fill(t.accent.opacity(0.12)))
                            .buttonStyle(.plain)
                    }
                }
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.surface))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.border, lineWidth: 1))

            ForEach(layouts) { floor in
                let _ = uploadRevision
                let customImage = FloorplanUploadStore.loadImage(for: floor.floorName)
                let isEditing = editingFloorName == floor.floorName && customImage != nil

                VStack(alignment: .leading, spacing: 10) {
                    HStack(alignment: .center) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(floor.floorName.uppercased())
                                .font(WcFont.label)
                                .foregroundStyle(t.ink)
                            Text("\(floor.blocks.count) \(floor.blocks.count == 1 ? "zone" : "zones") · \(customImage != nil ? "Custom plan" : "Auto blueprint")")
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                        HStack(spacing: 6) {
                            if customImage != nil {
                                Button(isEditing ? "Done" : "Place Rooms") {
                                    if isEditing {
                                        editingFloorName = nil
                                        selectedPinAreaId = nil
                                    } else {
                                        editingFloorName = floor.floorName
                                        selectedPinAreaId = floor.blocks.first?.areaId
                                    }
                                }
                                .font(WcFont.micro)
                                .foregroundStyle(isEditing ? t.accent : t.inkMuted)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 5)
                                .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(isEditing ? t.accent.opacity(0.14) : t.sunken))
                                .buttonStyle(.plain)

                                Button("Clear") {
                                    FloorplanUploadStore.clearFloor(floor.floorName)
                                    if editingFloorName == floor.floorName { editingFloorName = nil }
                                    uploadRevision &+= 1
                                }
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkMuted)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 5)
                                .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(t.sunken))
                                .buttonStyle(.plain)
                            }
                            Button(customImage != nil ? "Replace" : "Upload Plan") {
                                pendingUploadFloor = floor.floorName
                                showImporter = true
                            }
                            .font(WcFont.micro)
                            .foregroundStyle(t.accent)
                            .padding(.horizontal, 9)
                            .padding(.vertical, 5)
                            .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(t.accent.opacity(0.10)))
                            .buttonStyle(.plain)
                        }
                    }

                    if let customImage {
                        customFloorplanView(image: customImage, floor: floor, isEditing: isEditing)
                    } else {
                        architecturalBlueprintView(floor: floor)
                    }
                }
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(t.surface))
                .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(t.border, lineWidth: 1))
            }
        }
        .fileImporter(isPresented: $showImporter, allowedContentTypes: [.image]) { result in
            guard let floorName = pendingUploadFloor else { return }
            pendingUploadFloor = nil
            if case .success(let url) = result {
                let accessed = url.startAccessingSecurityScopedResource()
                defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                if let data = try? Data(contentsOf: url), FloorplanUploadStore.saveImageData(data, for: floorName) {
                    editingFloorName = floorName
                    selectedPinAreaId = layouts.first(where: { $0.floorName == floorName })?.blocks.first?.areaId
                    uploadRevision &+= 1
                }
            }
        }
    }

    // MARK: - Architectural Blueprint Canvas

    @ViewBuilder
    private func architecturalBlueprintView(floor: FloorplanLayoutEngine.FloorLayout) -> some View {
        let paperBg = t.isDark ? Color(hex: 0x0C121D) : Color(hex: 0xF6F3EC)
        let gridMinor = t.isDark ? Color(hex: 0x162133) : Color(hex: 0xE9E3D7)
        let gridMajor = t.isDark ? Color(hex: 0x1E2D45) : Color(hex: 0xDDD5C5)
        let wallColor = t.isDark ? Color(hex: 0xE6E8EB) : Color(hex: 0x232730)
        let partColor = t.isDark ? Color(hex: 0x8A8F98) : Color(hex: 0x383B42)
        let cadStroke = (t.isDark ? Color(hex: 0x63625D) : Color(hex: 0x52565E)).opacity(t.isDark ? 0.34 : 0.24)
        let canvasH: CGFloat = floor.blocks.count <= 1 ? 132 : (floor.blocks.count <= 2 ? 170 : (floor.blocks.count <= 6 ? 240 : 296))

        GeometryReader { geo in
            let cw = geo.size.width
            let ch = geo.size.height
            ZStack(alignment: .topLeading) {
                Canvas { ctx, size in
                    // Drafting grid
                    var gx: CGFloat = 0
                    while gx <= size.width {
                        let major = abs((gx / 64).rounded() - (gx / 64)) < 0.05
                        var p = Path()
                        p.move(to: CGPoint(x: gx, y: 0))
                        p.addLine(to: CGPoint(x: gx, y: size.height))
                        ctx.stroke(p, with: .color(major ? gridMajor : gridMinor), lineWidth: 0.7)
                        gx += 16
                    }
                    var gy: CGFloat = 0
                    while gy <= size.height {
                        let major = abs((gy / 64).rounded() - (gy / 64)) < 0.05
                        var p = Path()
                        p.move(to: CGPoint(x: 0, y: gy))
                        p.addLine(to: CGPoint(x: size.width, y: gy))
                        ctx.stroke(p, with: .color(major ? gridMajor : gridMinor), lineWidth: 0.7)
                        gy += 16
                    }

                    // Rooms, heatmaps & subtle furniture silhouettes
                    for room in floor.blocks {
                        let rect = CGRect(x: size.width * room.x, y: size.height * room.y, width: size.width * room.w, height: size.height * room.h)
                        ctx.fill(Path(rect), with: .color(materialColor(room.archetype)))

                        let glow = glowColor(for: room)
                        if glow != .clear {
                            let center = CGPoint(x: rect.midX, y: rect.midY)
                            let rad = max(rect.width, rect.height) * 0.65
                            ctx.fill(
                                Path(rect),
                                with: .radialGradient(
                                    Gradient(colors: [glow, glow.opacity(0.25)]),
                                    center: center,
                                    startRadius: 2,
                                    endRadius: rad
                                )
                            )
                        }

                        drawFurniture(&ctx, archetype: room.archetype, rect: rect, stroke: cadStroke)
                        ctx.stroke(Path(rect), with: .color(partColor), lineWidth: 2)

                        // Door openings + swing arcs
                        for door in room.doors {
                            let dLen = min(20, min(rect.width, rect.height) * 0.32)
                            if door.edge == .bottom {
                                let cx = rect.minX + rect.width * door.pos
                                let y = rect.maxY
                                var gap = Path()
                                gap.move(to: CGPoint(x: cx - dLen / 2, y: y))
                                gap.addLine(to: CGPoint(x: cx + dLen / 2, y: y))
                                ctx.stroke(gap, with: .color(paperBg), lineWidth: 5)
                                var leaf = Path()
                                leaf.move(to: CGPoint(x: cx - dLen / 2, y: y))
                                leaf.addLine(to: CGPoint(x: cx - dLen / 2, y: y - dLen))
                                ctx.stroke(leaf, with: .color(wallColor), lineWidth: 1.3)
                                var arc = Path()
                                arc.addArc(center: CGPoint(x: cx - dLen / 2, y: y), radius: dLen, startAngle: .degrees(-90), endAngle: .degrees(0), clockwise: false)
                                ctx.stroke(arc, with: .color(partColor.opacity(0.65)), style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
                            } else if door.edge == .right {
                                let cy = rect.minY + rect.height * door.pos
                                let x = rect.maxX
                                var gap = Path()
                                gap.move(to: CGPoint(x: x, y: cy - dLen / 2))
                                gap.addLine(to: CGPoint(x: x, y: cy + dLen / 2))
                                ctx.stroke(gap, with: .color(paperBg), lineWidth: 5)
                                var leaf = Path()
                                leaf.move(to: CGPoint(x: x, y: cy - dLen / 2))
                                leaf.addLine(to: CGPoint(x: x - dLen, y: cy - dLen / 2))
                                ctx.stroke(leaf, with: .color(wallColor), lineWidth: 1.3)
                                var arc = Path()
                                arc.addArc(center: CGPoint(x: x, y: cy - dLen / 2), radius: dLen, startAngle: .degrees(90), endAngle: .degrees(180), clockwise: false)
                                ctx.stroke(arc, with: .color(partColor.opacity(0.65)), style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
                            }
                        }
                    }

                    // Perimeter wall + double-line windows
                    ctx.stroke(Path(CGRect(origin: .zero, size: size)), with: .color(wallColor), lineWidth: 3.5)
                    for room in floor.blocks {
                        let rect = CGRect(x: size.width * room.x, y: size.height * room.y, width: size.width * room.w, height: size.height * room.h)
                        for win in room.windows {
                            var gap = Path()
                            var pane = Path()
                            if win.edge == .top || win.edge == .bottom {
                                let span = rect.width * win.span
                                let x0 = rect.minX + rect.width * win.pos - span / 2
                                let y = win.edge == .top ? 0 : size.height
                                gap.move(to: CGPoint(x: x0, y: y))
                                gap.addLine(to: CGPoint(x: x0 + span, y: y))
                                pane.move(to: CGPoint(x: x0, y: y - 1))
                                pane.addLine(to: CGPoint(x: x0 + span, y: y - 1))
                                pane.move(to: CGPoint(x: x0, y: y + 1.5))
                                pane.addLine(to: CGPoint(x: x0 + span, y: y + 1.5))
                            } else {
                                let span = rect.height * win.span
                                let y0 = rect.minY + rect.height * win.pos - span / 2
                                let x = win.edge == .left ? 0 : size.width
                                gap.move(to: CGPoint(x: x, y: y0))
                                gap.addLine(to: CGPoint(x: x, y: y0 + span))
                                pane.move(to: CGPoint(x: x - 1, y: y0))
                                pane.addLine(to: CGPoint(x: x - 1, y: y0 + span))
                                pane.move(to: CGPoint(x: x + 1.5, y: y0))
                                pane.addLine(to: CGPoint(x: x + 1.5, y: y0 + span))
                            }
                            ctx.stroke(gap, with: .color(paperBg), lineWidth: 5)
                            ctx.stroke(pane, with: .color(Color(hex: 0x1684C4)), lineWidth: 1.2)
                        }
                    }
                }

                // Tappable room labels
                ForEach(floor.blocks) { room in
                    let rw = cw * room.w
                    let rh = ch * room.h
                    let compact = rh < 60 || rw < 90
                    Button {
                        Haptics.selection()
                        app.focusedAreaId = room.areaId
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(room.name)
                                .font(.system(size: compact ? 10 : 11.5, weight: .semibold))
                                .foregroundStyle(t.ink)
                                .lineLimit(1)
                            Spacer(minLength: 2)
                            HStack(spacing: 4) {
                                if room.lightsOn > 0 {
                                    Circle().fill(t.amber).frame(width: 5.5, height: 5.5)
                                }
                                Text(room.badgeText)
                                    .font(.system(size: compact ? 9.5 : 10.5, weight: .semibold))
                                    .foregroundStyle(room.occupied || room.lightsOn > 0 ? t.ink : t.inkMuted)
                                    .lineLimit(1)
                            }
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(RoundedRectangle(cornerRadius: 6, style: .continuous).fill(paperBg.opacity(0.84)))
                        }
                        .padding(8)
                        .frame(width: rw, height: rh, alignment: .topLeading)
                    }
                    .buttonStyle(.plain)
                    .offset(x: cw * room.x, y: ch * room.y)
                }
            }
        }
        .frame(height: canvasH)
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(paperBg))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(gridMajor, lineWidth: 1))
    }

    // MARK: - Custom Uploaded Floorplan Canvas

    @ViewBuilder
    private func customFloorplanView(image: UIImage, floor: FloorplanLayoutEngine.FloorLayout, isEditing: Bool) -> some View {
        let _ = uploadRevision
        let pins = floor.blocks.compactMap { b -> (FloorplanLayoutEngine.RoomBlock, (x: Double, y: Double))? in
            FloorplanUploadStore.getPin(areaId: b.areaId).map { (b, $0) }
        }
        let pinnedIds = Set(pins.map { $0.0.areaId })
        let unpinned = floor.blocks.filter { !pinnedIds.contains($0.areaId) }
        let aspect = min(max(image.size.width / max(image.size.height, 1), 0.65), 2.2)

        VStack(alignment: .leading, spacing: 8) {
            if isEditing {
                Text("Select a room, then tap its spot on your floorplan:")
                    .font(WcFont.micro)
                    .foregroundStyle(t.accent)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(floor.blocks) { b in
                            let sel = selectedPinAreaId == b.areaId
                            let placed = pinnedIds.contains(b.areaId)
                            Button("\(placed ? "✓ " : "")\(b.name)") {
                                selectedPinAreaId = b.areaId
                            }
                            .font(WcFont.micro)
                            .foregroundStyle(sel ? .white : (placed ? t.ink : t.inkMuted))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(sel ? t.accent : t.sunken))
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            GeometryReader { geo in
                ZStack(alignment: .topLeading) {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFit()
                        .frame(width: geo.size.width, height: geo.size.height)

                    Canvas { ctx, size in
                        for (room, pin) in pins {
                            let glow = glowColor(for: room)
                            if glow != .clear {
                                let center = CGPoint(x: size.width * pin.x, y: size.height * pin.y)
                                let rad = min(size.width, size.height) * 0.19
                                ctx.fill(
                                    Path(ellipseIn: CGRect(x: center.x - rad, y: center.y - rad, width: rad * 2, height: rad * 2)),
                                    with: .radialGradient(Gradient(colors: [glow, .clear]), center: center, startRadius: 2, endRadius: rad)
                                )
                            }
                        }
                    }

                    ForEach(pins, id: \.0.areaId) { room, pin in
                        Button {
                            if isEditing {
                                selectedPinAreaId = room.areaId
                            } else {
                                Haptics.selection()
                                app.focusedAreaId = room.areaId
                            }
                        } label: {
                            HStack(spacing: 4) {
                                if room.lightsOn > 0 {
                                    Circle().fill(t.amber).frame(width: 5.5, height: 5.5)
                                }
                                Text("\(room.name) · \(room.badgeText)")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(t.ink)
                                    .lineLimit(1)
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(t.surface.opacity(0.92)))
                            .overlay(RoundedRectangle(cornerRadius: 9, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                        .position(x: geo.size.width * pin.x, y: geo.size.height * pin.y)
                    }
                }
                .contentShape(Rectangle())
                .gesture(
                    SpatialTapGesture().onEnded { value in
                        guard isEditing, let aid = selectedPinAreaId else { return }
                        FloorplanUploadStore.setPin(
                            areaId: aid,
                            x: value.location.x / max(geo.size.width, 1),
                            y: value.location.y / max(geo.size.height, 1)
                        )
                        uploadRevision &+= 1
                    }
                )
            }
            .aspectRatio(aspect, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(isEditing ? t.accent : t.border, lineWidth: 1))

            if !isEditing && !unpinned.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(unpinned) { room in
                            Button("\(room.name) · \(room.badgeText)") {
                                app.focusedAreaId = room.areaId
                            }
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkMuted)
                            .padding(.horizontal, 9)
                            .padding(.vertical, 5)
                            .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(t.sunken))
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
    }

    private func materialColor(_ archetype: FloorplanLayoutEngine.RoomArchetype) -> Color {
        switch archetype {
        case .outdoors: return t.isDark ? Color(hex: 0x0F2933) : Color(hex: 0xE1F2F4)
        case .garage: return t.isDark ? Color(hex: 0x141B26) : Color(hex: 0xEBEAE4)
        case .kitchen, .bathroom: return t.isDark ? Color(hex: 0x111927) : Color(hex: 0xF0EFEA)
        default: return t.isDark ? Color(hex: 0x131B2A) : Color(hex: 0xFBF9F4)
        }
    }

    private func glowColor(for r: FloorplanLayoutEngine.RoomBlock) -> Color {
        switch overlay {
        case .standard:
            return r.lightsOn > 0 ? t.amber.opacity(0.22 + 0.16 * r.heatFraction) : .clear
        case .thermal:
            return Color(red: min(1.0, 0.22 + 0.78 * r.heatFraction), green: 0.42, blue: max(0.14, 1.0 - r.heatFraction)).opacity(t.isDark ? 0.36 : 0.26)
        case .power:
            return r.heatFraction > 0.04 ? t.amber.opacity(0.14 + 0.30 * r.heatFraction) : .clear
        case .presence:
            return r.occupied ? t.accent2.opacity(0.30) : .clear
        }
    }

    private func drawFurniture(_ ctx: inout GraphicsContext, archetype: FloorplanLayoutEngine.RoomArchetype, rect: CGRect, stroke: Color) {
        let l = rect.minX + rect.width * 0.10
        let tp = rect.minY + rect.height * 0.12
        let w = rect.width * 0.80
        let h = rect.height * 0.76
        guard w >= 28, h >= 24 else { return }
        switch archetype {
        case .kitchen:
            ctx.stroke(Path(CGRect(x: l, y: tp, width: w * 0.58, height: h * 0.18)), with: .color(stroke), lineWidth: 1)
            ctx.stroke(Path(CGRect(x: l, y: tp, width: w * 0.16, height: h * 0.62)), with: .color(stroke), lineWidth: 1)
            ctx.stroke(Path(roundedRect: CGRect(x: l + w * 0.34, y: tp + h * 0.36, width: w * 0.42, height: h * 0.24), cornerRadius: 4), with: .color(stroke), lineWidth: 1)
        case .living:
            ctx.stroke(Path(roundedRect: CGRect(x: l + w * 0.30, y: tp + h * 0.62, width: w * 0.42, height: h * 0.16), cornerRadius: 4), with: .color(stroke), lineWidth: 1)
            ctx.stroke(Path(roundedRect: CGRect(x: l + w * 0.58, y: tp + h * 0.34, width: w * 0.14, height: h * 0.44), cornerRadius: 4), with: .color(stroke), lineWidth: 1)
        case .bedroom:
            let bw = min(w * 0.46, h * 0.65)
            let bh = h * 0.60
            let bx = rect.midX - bw / 2
            let by = tp + h * 0.14
            ctx.stroke(Path(roundedRect: CGRect(x: bx, y: by, width: bw, height: bh), cornerRadius: 4), with: .color(stroke), lineWidth: 1)
        case .study:
            ctx.stroke(Path(roundedRect: CGRect(x: l + w * 0.25, y: tp + h * 0.20, width: w * 0.50, height: h * 0.20), cornerRadius: 3), with: .color(stroke), lineWidth: 1)
        case .bathroom:
            ctx.stroke(Path(CGRect(x: l + w * 0.55, y: tp + h * 0.12, width: w * 0.35, height: h * 0.72)), with: .color(stroke), lineWidth: 1)
        case .garage:
            ctx.stroke(Path(roundedRect: CGRect(x: l + w * 0.16, y: tp + h * 0.15, width: w * 0.68, height: h * 0.68), cornerRadius: 10), with: .color(stroke), style: StrokeStyle(lineWidth: 1, dash: [6, 5]))
        case .outdoors:
            let poolRect = CGRect(x: l + w * 0.48, y: tp + h * 0.16, width: w * 0.44, height: h * 0.68)
            ctx.fill(Path(roundedRect: poolRect, cornerRadius: 6), with: .color(Color(hex: 0x1684C4).opacity(0.16)))
            ctx.stroke(Path(roundedRect: poolRect, cornerRadius: 6), with: .color(stroke), lineWidth: 1)
        default:
            break
        }
    }

    private func colorFor(_ m: FloorplanLayoutEngine.FloorplanOverlay) -> Color {
        switch m {
        case .standard: return t.accent
        case .thermal: return .red
        case .power: return t.amber
        case .presence: return t.accent2
        }
    }
}

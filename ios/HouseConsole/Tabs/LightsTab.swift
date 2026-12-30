import SwiftUI
import HouseCore

// MARK: - Cohesive Lights Visual Helpers

enum CohesiveLightStyle {
    static let defaultWarmTint = Color(hex: 0xD9A95E)

    static let colourSwatches: [[Int]] = [
        [255, 228, 186], [255, 184, 102], [245, 138, 106], [226, 104, 126],
        [168, 120, 214], [102, 156, 232], [82, 194, 198], [132, 206, 152],
    ]

    static func kelvinColor(_ kelvin: Int) -> Color {
        let k = min(max(kelvin, 2000), 6500)
        if k <= 2700 {
            return Color.blend(Color(hex: 0xFFB252), with: Color(hex: 0xF3CA8C), amount: Double(k - 2000) / 700.0)
        } else if k <= 4000 {
            return Color.blend(Color(hex: 0xF3CA8C), with: Color(hex: 0xF2E6D2), amount: Double(k - 2700) / 1300.0)
        } else {
            return Color.blend(Color(hex: 0xF2E6D2), with: Color(hex: 0xCDE3FA), amount: Double(k - 4000) / 2500.0)
        }
    }

    static func displayTint(_ entity: Entity) -> Color? {
        guard entity.isOn else { return nil }
        if let rgb = DomainHelpers.lightRGB(entity) {
            return Color(red: Double(rgb[0]) / 255.0, green: Double(rgb[1]) / 255.0, blue: Double(rgb[2]) / 255.0)
        }
        if let k = entity.int("color_temp_kelvin") {
            return kelvinColor(k)
        }
        return defaultWarmTint
    }

    static func averageTint(_ lights: [Entity]) -> Color? {
        let tints = lights.compactMap { displayTint($0) }
        guard !tints.isEmpty else { return nil }
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0
        for c in tints {
            var cr: CGFloat = 0, cg: CGFloat = 0, cb: CGFloat = 0, ca: CGFloat = 0
            UIColor(c).getRed(&cr, green: &cg, blue: &cb, alpha: &ca)
            r += cr; g += cg; b += cb
        }
        let n = CGFloat(tints.count)
        return Color(red: Double(r / n), green: Double(g / n), blue: Double(b / n))
    }

    static func iconTint(tokens t: WcTokens, lampTint: Color?) -> Color {
        guard let lampTint else { return t.inkMuted }
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        UIColor(lampTint).getRed(&r, green: &g, blue: &b, alpha: &a)
        let maxC = max(r, max(g, b))
        let minC = min(r, min(g, b))
        let sat = maxC > 0.01 ? (maxC - minC) / maxC : 0
        return sat > 0.18 ? lampTint : t.amber
    }

    static func sceneGradient(_ scene: Entity) -> [Color] {
        let n = scene.name.lowercased()
        if n.contains("morning") || n.contains("wake") || n.contains("bright") {
            return DomainHelpers.lightScenePresets[0].gradientHexes.map { Color(hex: $0) }
        }
        if n.contains("dinner") || n.contains("warm") || n.contains("cook") {
            return DomainHelpers.lightScenePresets[1].gradientHexes.map { Color(hex: $0) }
        }
        if n.contains("evening") || n.contains("sunset") || n.contains("relax") || n.contains("cozy") {
            return DomainHelpers.lightScenePresets[2].gradientHexes.map { Color(hex: $0) }
        }
        if n.contains("movie") || n.contains("cinema") || n.contains("tv") {
            return DomainHelpers.lightScenePresets[3].gradientHexes.map { Color(hex: $0) }
        }
        if n.contains("night") || n.contains("sleep") || n.contains("bed") || n.contains("dim") {
            return DomainHelpers.lightScenePresets[5].gradientHexes.map { Color(hex: $0) }
        }
        let palettes: [[UInt32]] = [
            [0xDFC18D, 0xB38E6A, 0x7D6E76],
            [0x93B3C4, 0x6B859D, 0x4C5B74],
            [0xC8A692, 0x9E7B74, 0x6C5968],
            [0xA9C0A6, 0x789682, 0x4F6B66],
        ]
        let idx = abs(scene.id.hashValue) % palettes.count
        return palettes[idx].map { Color(hex: $0) }
    }
}

// MARK: - Architectural Light Control Buttons

struct LightPowerSquircleButton: View {
    @Environment(\.wcTokens) private var t
    let isOn: Bool
    var enabled: Bool = true
    var size: CGFloat = 42
    var cornerRadius: CGFloat = 21
    let action: () -> Void

    var body: some View {
        Button {
            Haptics.light()
            action()
        } label: {
            Image(systemName: "power")
                .font(.system(size: size * 0.42, weight: .semibold))
                .foregroundStyle(isOn ? Color.white : t.inkMuted)
                .frame(width: size, height: size)
                .background(Circle().fill(isOn ? t.amber : t.sunken))
                .overlay(Circle().strokeBorder(isOn ? Color.clear : t.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1.0 : 0.45)
        .animation(.easeInOut(duration: 0.18), value: isOn)
    }
}

struct LightPaletteCircleButton: View {
    @Environment(\.wcTokens) private var t
    let active: Bool
    let lampTint: Color?
    var size: CGFloat = 40
    let action: () -> Void

    var body: some View {
        let accent = CohesiveLightStyle.iconTint(tokens: t, lampTint: lampTint ?? CohesiveLightStyle.defaultWarmTint)
        Button {
            Haptics.selection()
            action()
        } label: {
            Image(systemName: "paintpalette")
                .font(.system(size: size * 0.42, weight: .medium))
                .foregroundStyle(active ? accent : t.inkMuted)
                .frame(width: size, height: size)
                .background(Circle().fill(active ? accent.opacity(t.isDark ? 0.20 : 0.16) : t.sunken))
                .overlay(Circle().strokeBorder(active ? accent.opacity(0.45) : t.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Tune colour and warmth")
    }
}

struct LightExpandSquareButton: View {
    @Environment(\.wcTokens) private var t
    let expanded: Bool
    var size: CGFloat = 40
    var cornerRadius: CGFloat = 12
    let action: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        Button {
            Haptics.selection()
            action()
        } label: {
            Image(systemName: "chevron.down")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(t.inkMuted)
                .rotationEffect(.degrees(expanded ? 180 : 0))
                .frame(width: size, height: size)
                .background(shape.fill(t.sunken))
                .overlay(shape.strokeBorder(t.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .animation(.spring(response: 0.26, dampingFraction: 0.85), value: expanded)
    }
}

// MARK: - Atmospheric Scene Swatch Strip

struct LightSceneSwatchStrip: View {
    @Environment(\.wcTokens) private var t

    let activePresetId: String?
    let onSelectPreset: (DomainHelpers.LightScenePresetSpec) -> Void
    var includeCuratedPresets: Bool = true
    var haScenes: [Entity] = []
    var onActivateHaScene: ((Entity) -> Void)? = nil
    var onCanvas: Bool = true

    var body: some View {
        let tileBg = onCanvas ? t.surface : t.sunken
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                if includeCuratedPresets {
                ForEach(DomainHelpers.lightScenePresets) { preset in
                    let active = preset.id == activePresetId
                    let dotColor = Color(hex: preset.dotHex)
                    let shape = RoundedRectangle(cornerRadius: 18, style: .continuous)
                    Button {
                        Haptics.light()
                        onSelectPreset(preset)
                    } label: {
                        VStack(spacing: 8) {
                            swatchSquare(colors: preset.gradientHexes.map { Color(hex: $0) })
                            VStack(spacing: 2) {
                                Text(preset.label)
                                    .font(WcFont.semiBold(12.5))
                                    .foregroundStyle(t.ink)
                                    .lineLimit(1)
                                HStack(spacing: 4) {
                                    if active {
                                        Circle()
                                            .fill(dotColor)
                                            .frame(width: 6, height: 6)
                                    }
                                    Text("\(preset.brightnessPct) %")
                                        .font(WcFont.medium(11.5))
                                        .foregroundStyle(active ? t.ink.opacity(0.82) : t.inkMuted)
                                }
                            }
                        }
                        .frame(width: 90)
                        .padding(.vertical, 10)
                        .background(shape.fill(tileBg))
                        .overlay(
                            shape.strokeBorder(
                                active ? dotColor.opacity(t.isDark ? 0.36 : 0.44) : t.border,
                                lineWidth: 1
                            )
                        )
                        .shadow(color: (!t.isDark && onCanvas) ? Color.black.opacity(0.035) : .clear, radius: 6, y: 2)
                    }
                    .buttonStyle(.plain)
                }
                }

                if let onActivateHaScene, !haScenes.isEmpty {
                    ForEach(haScenes) { scene in
                        let shape = RoundedRectangle(cornerRadius: 18, style: .continuous)
                        Button {
                            Haptics.light()
                            onActivateHaScene(scene)
                        } label: {
                            VStack(spacing: 8) {
                                swatchSquare(colors: CohesiveLightStyle.sceneGradient(scene))
                                VStack(spacing: 2) {
                                    Text(scene.name)
                                        .font(WcFont.semiBold(12.5))
                                        .foregroundStyle(t.ink)
                                        .lineLimit(1)
                                    Text("Scene")
                                        .font(WcFont.medium(11.5))
                                        .foregroundStyle(t.inkMuted)
                                }
                            }
                            .frame(width: 90)
                            .padding(.vertical, 10)
                            .background(shape.fill(tileBg))
                            .overlay(shape.strokeBorder(t.border, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.vertical, 2)
        }
    }

    private func swatchSquare(colors: [Color]) -> some View {
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        return ZStack {
            LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing)
            RadialGradient(
                colors: [Color.white.opacity(0.22), .clear],
                center: UnitPoint(x: 0.22, y: 0.20),
                startRadius: 2,
                endRadius: 56
            )
        }
        .frame(width: 68, height: 68)
        .clipShape(shape)
        .overlay(shape.strokeBorder(Color.white.opacity(t.isDark ? 0.14 : 0.35), lineWidth: 0.75))
    }
}

// MARK: - Inline Warmth & Colour Tuner

struct LightTuneDrawerView: View {
    @Environment(\.wcTokens) private var t

    let hasKelvin: Bool
    let hasColor: Bool
    let currentKelvin: Int
    let minKelvin: Int
    let maxKelvin: Int
    let currentRgb: [Int]?
    var effects: [String] = []
    var currentEffect: String? = nil
    let onKelvin: (Int) -> Void
    let onRgb: ([Int]) -> Void
    var onEffect: ((String) -> Void)? = nil

    @State private var kelvinDrag: Double?

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Divider().overlay(t.border)

            if hasKelvin {
                let lo = Double(minKelvin)
                let hi = Double(max(maxKelvin, minKelvin + 100))
                let cur = min(max(Double(currentKelvin), lo), hi)
                let shownK = Int((kelvinDrag ?? cur).rounded())
                let frac = (Double(shownK) - lo) / (hi - lo)
                let shape = RoundedRectangle(cornerRadius: 11, style: .continuous)

                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text("WARMTH")
                            .font(WcFont.label)
                            .tracking(1.0)
                            .foregroundStyle(t.inkMuted)
                        Spacer()
                        Text("\(shownK) K")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.ink)
                    }
                    GeometryReader { geo in
                        let w = max(geo.size.width, 1)
                        let cx = w > 20 ? min(max(w * frac, 10), w - 10) : (w * 0.5)
                        ZStack(alignment: .leading) {
                            LinearGradient(
                                colors: [Color(hex: 0xF3B462), Color(hex: 0xF8E5C2), Color(hex: 0xF4F6FA), Color(hex: 0xBBDDF8)],
                                startPoint: .leading,
                                endPoint: .trailing
                            )
                            Capsule()
                                .fill(Color(hex: 0x2B2F38))
                                .frame(width: 4, height: 16)
                                .shadow(color: Color.black.opacity(0.25), radius: 2)
                                .position(x: cx, y: 16)
                        }
                        .clipShape(shape)
                        .overlay(shape.strokeBorder(t.border, lineWidth: 1))
                        .contentShape(Rectangle())
                        .gesture(
                            DragGesture(minimumDistance: 0)
                                .onChanged { value in
                                    let f = min(max(value.location.x / w, 0), 1)
                                    kelvinDrag = lo + f * (hi - lo)
                                }
                                .onEnded { value in
                                    let f = min(max(value.location.x / w, 0), 1)
                                    let target = Int((lo + f * (hi - lo)).rounded())
                                    kelvinDrag = nil
                                    Haptics.light()
                                    onKelvin(target)
                                }
                        )
                    }
                    .frame(height: 32)
                }
            }

            if hasColor {
                VStack(alignment: .leading, spacing: 8) {
                    Text("COLOUR")
                        .font(WcFont.label)
                        .tracking(1.0)
                        .foregroundStyle(t.inkMuted)
                    WcFlowLayout(spacing: 10, lineSpacing: 10) {
                        ForEach(CohesiveLightStyle.colourSwatches, id: \.self) { rgb in
                            let selected = currentRgb.map { cur in
                                cur.count >= 3 && abs(cur[0] - rgb[0]) < 28 && abs(cur[1] - rgb[1]) < 28 && abs(cur[2] - rgb[2]) < 28
                            } ?? false
                            Button {
                                Haptics.light()
                                onRgb(rgb)
                            } label: {
                                Circle()
                                    .fill(Color(red: Double(rgb[0]) / 255.0, green: Double(rgb[1]) / 255.0, blue: Double(rgb[2]) / 255.0))
                                    .frame(width: 34, height: 34)
                                    .overlay(
                                        Circle().strokeBorder(
                                            selected ? t.ink : Color.white.opacity(t.isDark ? 0.22 : 0.45),
                                            lineWidth: selected ? 2.5 : 1
                                        )
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            if !effects.isEmpty, let onEffect {
                VStack(alignment: .leading, spacing: 8) {
                    Text("EFFECT")
                        .font(WcFont.label)
                        .tracking(1.0)
                        .foregroundStyle(t.inkMuted)
                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        ForEach(Array(effects.prefix(12)), id: \.self) { effect in
                            let active = effect == currentEffect
                            Button {
                                Haptics.light()
                                onEffect(effect)
                            } label: {
                                Text(effect)
                                    .font(WcFont.medium(12))
                                    .foregroundStyle(active ? (t.isDark ? Color(hex: 0x131519) : .white) : t.ink)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(Capsule().fill(active ? (t.isDark ? Color(hex: 0xE7E9EF) : Color(hex: 0x434750)) : t.sunken))
                                    .overlay(Capsule().strokeBorder(active ? Color.clear : t.border, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
        .padding(.top, 14)
    }
}

// MARK: - Compact Expandable Light Row

struct CompactLightRowView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let entity: Entity
    @State private var tuneOpen = false

    var body: some View {
        let dimmable = DomainHelpers.lightSupportsBrightness(entity)
        let hasKelvin = DomainHelpers.lightSupportsColorTemp(entity)
        let hasColor = DomainHelpers.lightSupportsRGB(entity)
        let effects = entity.strings("effect_list")
        let hasTune = hasKelvin || hasColor || !effects.isEmpty
        let pct = DomainHelpers.lightBrightnessPct(entity)
        let tint = CohesiveLightStyle.displayTint(entity)
        let iconFg = CohesiveLightStyle.iconTint(tokens: t, lampTint: tint)
        let since = DomainHelpers.formatLightSince([entity])

        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                RoundedRectangle(cornerRadius: 11, style: .continuous)
                    .fill(entity.isOn ? (tint ?? CohesiveLightStyle.defaultWarmTint).opacity(0.16) : t.sunken)
                    .frame(width: 36, height: 36)
                    .overlay {
                        Image(systemName: entity.isOn ? "lightbulb.fill" : "lightbulb")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(iconFg)
                    }

                VStack(alignment: .leading, spacing: 2) {
                    Text(entity.name)
                        .font(WcFont.semiBold(14.5))
                        .foregroundStyle(t.ink)
                        .lineLimit(1)
                    Text(subtitle(dimmable: dimmable, pct: pct, since: since))
                        .font(WcFont.regular(12))
                        .foregroundStyle(t.inkMuted)
                        .lineLimit(1)
                }

                Spacer(minLength: 4)

                if hasTune {
                    LightPaletteCircleButton(active: tuneOpen, lampTint: tint, size: 34) {
                        withAnimation(.spring(response: 0.26, dampingFraction: 0.85)) { tuneOpen.toggle() }
                    }
                }
                LightPowerSquircleButton(isOn: entity.isOn, enabled: entity.available, size: 36, cornerRadius: 11) {
                    app.toggleEntity(entity)
                }
            }

            if dimmable {
                BrightnessTouchBar(
                    isOn: entity.isOn,
                    percent: pct,
                    available: entity.available,
                    tintColor: tint,
                    barHeight: 36,
                    cornerRadius: 11
                ) { newPct in
                    app.setLightBrightness(entity, pct: newPct)
                }
            }

            if tuneOpen && hasTune {
                LightTuneDrawerView(
                    hasKelvin: hasKelvin,
                    hasColor: hasColor,
                    currentKelvin: entity.int("color_temp_kelvin") ?? 3000,
                    minKelvin: entity.int("min_color_temp_kelvin") ?? 2200,
                    maxKelvin: entity.int("max_color_temp_kelvin") ?? 6500,
                    currentRgb: DomainHelpers.lightRGB(entity),
                    effects: effects,
                    currentEffect: entity.str("effect"),
                    onKelvin: { k in app.setLightData(entity, data: ["color_temp_kelvin": .int(Int64(k))]) },
                    onRgb: { rgb in app.setLightData(entity, data: ["rgb_color": .array(rgb.map { .int(Int64($0)) })]) },
                    onEffect: { eff in app.setLightData(entity, data: ["effect": .string(eff)]) }
                )
                .transition(.opacity.combined(with: .move(edge: .top)))
            }
        }
        .padding(.vertical, 10)
    }

    private func subtitle(dimmable: Bool, pct: Int, since: String?) -> String {
        if !entity.available { return "Unavailable" }
        if !entity.isOn { return "Off" }
        if let since, dimmable { return "\(pct) % · \(since)" }
        if let since { return "On · \(since)" }
        return dimmable ? "\(pct) %" : "On"
    }
}

// MARK: - Unified Room Lights Control Card (Image 2 style)

struct RoomLightsControlCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let title: String
    let subtitle: String
    let roomName: String
    let lights: [Entity]
    var symbolName: String = "lightbulb"
    @Binding var expanded: Bool

    @State private var tuneOpen = false

    var body: some View {
        let anyOn = lights.contains(where: \.isOn)
        let anyAvail = lights.contains(where: \.available)
        let anyDim = lights.contains(where: { DomainHelpers.lightSupportsBrightness($0) })
        let anyKelvin = lights.contains(where: { DomainHelpers.lightSupportsColorTemp($0) })
        let anyColor = lights.contains(where: { DomainHelpers.lightSupportsRGB($0) })
        let canTune = anyKelvin || anyColor
        let avgPct = DomainHelpers.lightAverageBrightnessPct(lights)
        let avgTint = CohesiveLightStyle.averageTint(lights)
        let iconFg = CohesiveLightStyle.iconTint(tokens: t, lampTint: avgTint)

        WcCard(padding: 18, cornerRadius: 24) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 12) {
                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                        .fill(anyOn ? (avgTint ?? CohesiveLightStyle.defaultWarmTint).opacity(0.16) : t.sunken)
                        .frame(width: 42, height: 42)
                        .overlay {
                            Image(systemName: anyOn ? "\(symbolName).fill" : symbolName)
                                .font(.system(size: 18, weight: .semibold))
                                .foregroundStyle(iconFg)
                        }

                    VStack(alignment: .leading, spacing: 2) {
                        Text(title)
                            .font(WcFont.semiBold(16))
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                        Text(subtitle)
                            .font(WcFont.regular(12.5))
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(1)
                    }

                    Spacer(minLength: 4)

                    if canTune {
                        LightPaletteCircleButton(active: tuneOpen, lampTint: avgTint, size: 40) {
                            withAnimation(.spring(response: 0.26, dampingFraction: 0.85)) { tuneOpen.toggle() }
                        }
                    }

                    LightPowerSquircleButton(isOn: anyOn, enabled: anyAvail, size: 42, cornerRadius: 13) {
                        app.setRoomLights(roomName: roomName, lightIds: lights.map(\.id), turnOn: !anyOn)
                    }
                }

                HStack(spacing: 8) {
                    if anyDim {
                        BrightnessTouchBar(
                            isOn: anyOn,
                            percent: avgPct,
                            available: anyAvail,
                            tintColor: avgTint,
                            barHeight: 40,
                            cornerRadius: 12
                        ) { pct in
                            app.setGroupLightsBrightness(label: roomName, lights: lights, pct: pct)
                        }
                    } else {
                        let onCount = lights.filter(\.isOn).count
                        let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
                        Button {
                            app.setRoomLights(roomName: roomName, lightIds: lights.map(\.id), turnOn: !anyOn)
                        } label: {
                            HStack {
                                Spacer()
                                Text(onCount > 0 ? "\(onCount) of \(lights.count) on" : "Off")
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(t.inkMuted)
                            }
                            .padding(.horizontal, 12)
                            .frame(height: 40)
                            .background(shape.fill(t.sunken))
                            .overlay(shape.strokeBorder(t.border, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }

                    if !lights.isEmpty {
                        LightExpandSquareButton(expanded: expanded, size: 40, cornerRadius: 12) {
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) { expanded.toggle() }
                        }
                    }
                }
                .padding(.top, 14)

                if tuneOpen && canTune {
                    let kLights = lights.filter { DomainHelpers.lightSupportsColorTemp($0) }
                    let minK = kLights.compactMap { $0.int("min_color_temp_kelvin") }.max() ?? 2200
                    let maxK = max(kLights.compactMap { $0.int("max_color_temp_kelvin") }.min() ?? 6500, minK + 100)
                    let curK = kLights.filter(\.isOn).compactMap { $0.int("color_temp_kelvin") }.first ?? 3000
                    LightTuneDrawerView(
                        hasKelvin: anyKelvin,
                        hasColor: anyColor,
                        currentKelvin: curK,
                        minKelvin: minK,
                        maxKelvin: maxK,
                        currentRgb: lights.first(where: \.isOn).flatMap { DomainHelpers.lightRGB($0) },
                        onKelvin: { k in app.setGroupLightsKelvin(label: roomName, lights: lights, kelvin: k) },
                        onRgb: { rgb in app.setGroupLightsRGB(label: roomName, lights: lights, rgb: rgb) }
                    )
                    .transition(.opacity.combined(with: .move(edge: .top)))
                }

                if expanded && !lights.isEmpty {
                    VStack(spacing: 0) {
                        ForEach(lights) { light in
                            Divider().overlay(t.border)
                            CompactLightRowView(entity: light)
                        }
                    }
                    .padding(.top, 12)
                    .transition(.opacity.combined(with: .move(edge: .top)))
                }
            }
        }
    }
}

// MARK: - Room Lights Sheet (Image 1 modal experience)

struct RoomLightsSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    let title: String
    let roomName: String
    let lights: [Entity]
    var haScenes: [Entity] = []

    @State private var expandedLights: Bool
    @State private var tuneOpen = false
    @State private var optimisticPresetId: String?

    init(title: String, roomName: String, lights: [Entity], haScenes: [Entity] = []) {
        self.title = title
        self.roomName = roomName
        self.lights = lights
        self.haScenes = haScenes
        let hasColorOrScenes = lights.contains(where: {
            DomainHelpers.lightSupportsColorTemp($0) || DomainHelpers.lightSupportsRGB($0)
        }) || !haScenes.isEmpty
        self._expandedLights = State(initialValue: !hasColorOrScenes)
    }

    var body: some View {
        let onCount = lights.filter(\.isOn).count
        let anyOn = onCount > 0
        let anyAvail = lights.contains(where: \.available)
        let anyDim = lights.contains(where: { DomainHelpers.lightSupportsBrightness($0) })
        let anyKelvin = lights.contains(where: { DomainHelpers.lightSupportsColorTemp($0) })
        let anyColor = lights.contains(where: { DomainHelpers.lightSupportsRGB($0) })
        let canTune = anyKelvin || anyColor
        let avgPct = DomainHelpers.lightAverageBrightnessPct(lights)
        let avgTint = CohesiveLightStyle.averageTint(lights)
        let since = DomainHelpers.formatLightSince(lights)
        let matched = DomainHelpers.matchLightScenePreset(lights)
        let activePresetId = matched ?? (anyOn ? optimisticPresetId : nil)

        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Text(title)
                        .font(WcFont.bold(21))
                        .foregroundStyle(t.ink)
                    Spacer()
                    Button {
                        dismiss()
                    } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(t.inkMuted)
                            .frame(width: 34, height: 34)
                    }
                    .buttonStyle(.plain)
                }

                WcCard(padding: 18, cornerRadius: 24) {
                    VStack(alignment: .leading, spacing: 0) {
                        HStack(spacing: 12) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(anyOn ? "\(onCount) of \(lights.count) on" : "All \(lights.count) off")
                                    .font(WcFont.bold(18.5))
                                    .foregroundStyle(t.ink)
                                Text(since ?? (anyOn ? "On" : "Tap a scene or power on"))
                                    .font(WcFont.regular(12.5))
                                    .foregroundStyle(t.inkMuted)
                            }
                            Spacer()
                            if canTune {
                                LightPaletteCircleButton(active: tuneOpen, lampTint: avgTint, size: 40) {
                                    withAnimation(.spring(response: 0.26, dampingFraction: 0.85)) { tuneOpen.toggle() }
                                }
                            }
                            LightPowerSquircleButton(isOn: anyOn, enabled: anyAvail, size: 44, cornerRadius: 14) {
                                app.setRoomLights(roomName: roomName, lightIds: lights.map(\.id), turnOn: !anyOn)
                            }
                        }

                        HStack(spacing: 8) {
                            if anyDim {
                                BrightnessTouchBar(
                                    isOn: anyOn,
                                    percent: avgPct,
                                    available: anyAvail,
                                    tintColor: avgTint,
                                    barHeight: 40,
                                    cornerRadius: 12
                                ) { pct in
                                    app.setGroupLightsBrightness(label: roomName, lights: lights, pct: pct)
                                }
                            }
                            if !lights.isEmpty {
                                LightExpandSquareButton(expanded: expandedLights, size: 40, cornerRadius: 12) {
                                    withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) { expandedLights.toggle() }
                                }
                            }
                        }
                        .padding(.top, 16)

                        if tuneOpen && canTune {
                            let kLights = lights.filter { DomainHelpers.lightSupportsColorTemp($0) }
                            let minK = kLights.compactMap { $0.int("min_color_temp_kelvin") }.max() ?? 2200
                            let maxK = max(kLights.compactMap { $0.int("max_color_temp_kelvin") }.min() ?? 6500, minK + 100)
                            let curK = kLights.filter(\.isOn).compactMap { $0.int("color_temp_kelvin") }.first ?? 3000
                            LightTuneDrawerView(
                                hasKelvin: anyKelvin,
                                hasColor: anyColor,
                                currentKelvin: curK,
                                minKelvin: minK,
                                maxKelvin: maxK,
                                currentRgb: lights.first(where: \.isOn).flatMap { DomainHelpers.lightRGB($0) },
                                onKelvin: { k in app.setGroupLightsKelvin(label: roomName, lights: lights, kelvin: k) },
                                onRgb: { rgb in app.setGroupLightsRGB(label: roomName, lights: lights, rgb: rgb) }
                            )
                        }

                        if expandedLights && !lights.isEmpty {
                            VStack(spacing: 0) {
                                ForEach(lights) { light in
                                    Divider().overlay(t.border)
                                    CompactLightRowView(entity: light)
                                }
                            }
                            .padding(.top, 12)
                        }
                    }
                }

                let showScenes = anyKelvin || anyColor || !haScenes.isEmpty
                if showScenes {
                    LightSceneSwatchStrip(
                        activePresetId: activePresetId,
                        onSelectPreset: { preset in
                            optimisticPresetId = preset.id
                            app.applyLightScenePreset(label: roomName, lights: lights, preset: preset, preferLitOnly: false)
                        },
                        includeCuratedPresets: anyKelvin || anyColor,
                        haScenes: haScenes,
                        onActivateHaScene: { sc in app.activateHaScene(sc) },
                        onCanvas: true
                    )
                }
            }
            .padding(20)
        }
        .background(t.canvas.ignoresSafeArea())
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

// MARK: - Cohesive Lights Tab

struct LightsTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    @State private var selectedFilter = "all" // "all", "on", or floor name
    @State private var expandedRoomIds: Set<String> = []
    @State private var globalTuneOpen = false
    @State private var optimisticPresetId: String?
    @AppStorage("lights_view_mode") private var viewMode = "list"
    @AppStorage("lights_fade_sec") private var fadeSec = 1
    @State private var pinnedRoomIds: Set<String> = []
    @State private var sheetRoom: LightRoom?

    private var allRooms: [LightRoom] { app.lightRooms }

    private var floors: [String] {
        var seen = Set<String>()
        return allRooms.compactMap { r in
            guard let f = r.floor, !f.isEmpty, seen.insert(f).inserted else { return nil }
            return f
        }
    }

    private var sortMode: TabSortMode { app.sortMode(for: "lights") }

    private var filteredRooms: [LightRoom] {
        let base = selectedFilter == "all" ? allRooms : (selectedFilter == "on" ? allRooms.filter { $0.onCount > 0 } : allRooms.filter { $0.floor == selectedFilter })
        return TabSort.sortByMode(base, mode: sortMode, nameOf: \.name) {
            TabSort.effectiveGroupLastUsedSec(entityIds: $0.lights.map(\.id), entities: app.visibleEntities, localTouches: app.recencyTouches, historyTimes: app.recencyHistoryTimes)
        }
    }

    private var scopedLights: [Entity] {
        var seen = Set<String>()
        return filteredRooms.flatMap(\.lights).filter { seen.insert($0.id).inserted }
    }

    private var haScenes: [Entity] {
        app.visibleEntities.values
            .filter { $0.domain == "scene" && $0.available }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
            .prefix(8)
            .map { $0 }
    }

    var body: some View {
        let totalOn = app.lightsOnCount
        let totalCount = app.allIndividualLights.count
        let scopedOn = scopedLights.filter(\.isOn).count
        let scopedAnyOn = scopedOn > 0
        let avgPct = DomainHelpers.lightAverageBrightnessPct(scopedLights)
        let avgTint = CohesiveLightStyle.averageTint(scopedLights)
        let since = DomainHelpers.formatLightSince(scopedLights)
        let anyKelvin = scopedLights.contains(where: { DomainHelpers.lightSupportsColorTemp($0) })
        let anyColor = scopedLights.contains(where: { DomainHelpers.lightSupportsRGB($0) })
        let matched = DomainHelpers.matchLightScenePreset(scopedLights)
        let activePresetId = matched ?? (scopedAnyOn ? optimisticPresetId : nil)
        let allExpanded = !filteredRooms.isEmpty && filteredRooms.allSatisfy { expandedRoomIds.contains($0.id) }

        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if allRooms.isEmpty {
                    EmptyStateCard(
                        symbol: "lightbulb.slash",
                        title: "No Lights Found",
                        message: "Home Assistant light entities assigned to rooms will appear here automatically."
                    )
                } else {
                // Native House Console Summary Hero Card
                let heroAccent = scopedAnyOn ? t.amber : t.accent2
                let litRooms = filteredRooms.filter { $0.onCount > 0 }.count
                WcCard(padding: 20, cornerRadius: 24) {
                    VStack(alignment: .leading, spacing: 0) {
                        HStack(spacing: 12) {
                            RoundedRectangle(cornerRadius: 13, style: .continuous)
                                .fill(heroAccent.opacity(t.isDark ? 0.20 : 0.14))
                                .frame(width: 42, height: 42)
                                .overlay {
                                    Image(systemName: "lightbulb.2.fill")
                                        .font(.system(size: 18, weight: .semibold))
                                        .foregroundStyle(heroAccent)
                                }
                            VStack(alignment: .leading, spacing: 2) {
                                let headline: String = {
                                    if selectedFilter == "all" || selectedFilter == "on" {
                                        return totalOn > 0 ? "\(totalOn) of \(totalCount) lights on" : "All \(totalCount) lights off"
                                    }
                                    return scopedOn > 0 ? "\(scopedOn) of \(scopedLights.count) lights on" : "All \(scopedLights.count) lights off"
                                }()
                                Text(headline)
                                    .font(WcFont.semiBold(18))
                                    .foregroundStyle(t.ink)
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.85)

                                let sub: String = {
                                    if let since, litRooms > 0 {
                                        return "\(since) · \(litRooms) \(litRooms == 1 ? "room" : "rooms")"
                                    }
                                    if let since { return since }
                                    if scopedAnyOn { return "\(litRooms) \(litRooms == 1 ? "room" : "rooms") lit" }
                                    return "\(filteredRooms.count) \(filteredRooms.count == 1 ? "room" : "rooms") ready"
                                }()
                                Text(sub)
                                    .font(WcFont.regular(12))
                                    .foregroundStyle(t.inkMuted)
                                    .lineLimit(1)
                            }
                            Spacer(minLength: 4)
                            if anyKelvin || anyColor {
                                LightPaletteCircleButton(active: globalTuneOpen, lampTint: avgTint, size: 38) {
                                    withAnimation(.spring(response: 0.26, dampingFraction: 0.85)) { globalTuneOpen.toggle() }
                                }
                            }
                            Button {
                                Haptics.medium()
                                if scopedAnyOn {
                                    if selectedFilter == "all" || selectedFilter == "on" {
                                        app.turnOffAllLights()
                                    } else {
                                        app.setRoomLights(roomName: selectedFilter, lightIds: scopedLights.map(\.id), turnOn: false)
                                    }
                                } else {
                                    app.setRoomLights(
                                        roomName: selectedFilter == "all" ? "Home" : selectedFilter,
                                        lightIds: scopedLights.map(\.id),
                                        turnOn: true
                                    )
                                }
                            } label: {
                                HStack(spacing: 5) {
                                    Image(systemName: scopedAnyOn ? "power" : "lightbulb.fill")
                                        .font(.system(size: 12, weight: .bold))
                                    Text(scopedAnyOn ? "All Off" : "All On")
                                        .font(WcFont.semiBold(12))
                                        .lineLimit(1)
                                }
                                .fixedSize(horizontal: true, vertical: false)
                                .foregroundStyle(Color.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(Capsule().fill(t.amber))
                            }
                            .buttonStyle(.plain)
                            .disabled(!scopedLights.contains(where: \.available))
                            .opacity(scopedLights.contains(where: \.available) ? 1.0 : 0.45)
                        }

                        HStack(spacing: 8) {
                            BrightnessTouchBar(
                                isOn: scopedAnyOn,
                                percent: avgPct,
                                available: scopedLights.contains(where: \.available),
                                tintColor: avgTint,
                                barHeight: 40,
                                cornerRadius: 12
                            ) { pct in
                                let label = (selectedFilter == "all" || selectedFilter == "on") ? "Lights" : selectedFilter
                                app.setGroupLightsBrightness(label: label, lights: scopedLights, pct: pct)
                            }
                            if !filteredRooms.isEmpty {
                                LightExpandSquareButton(expanded: allExpanded, size: 40, cornerRadius: 12) {
                                    withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) {
                                        if allExpanded {
                                            expandedRoomIds.removeAll()
                                        } else {
                                            expandedRoomIds = Set(filteredRooms.map(\.id))
                                        }
                                    }
                                }
                            }
                        }
                        .padding(.top, 14)

                        if globalTuneOpen && (anyKelvin || anyColor) {
                            let kLights = scopedLights.filter { DomainHelpers.lightSupportsColorTemp($0) }
                            let minK = kLights.compactMap { $0.int("min_color_temp_kelvin") }.max() ?? 2200
                            let maxK = max(kLights.compactMap { $0.int("max_color_temp_kelvin") }.min() ?? 6500, minK + 100)
                            let curK = kLights.filter(\.isOn).compactMap { $0.int("color_temp_kelvin") }.first ?? 3000
                            let label = (selectedFilter == "all" || selectedFilter == "on") ? "Lights" : selectedFilter
                            LightTuneDrawerView(
                                hasKelvin: anyKelvin,
                                hasColor: anyColor,
                                currentKelvin: curK,
                                minKelvin: minK,
                                maxKelvin: maxK,
                                currentRgb: scopedLights.first(where: \.isOn).flatMap { DomainHelpers.lightRGB($0) },
                                onKelvin: { k in app.setGroupLightsKelvin(label: label, lights: scopedLights, kelvin: k) },
                                onRgb: { rgb in app.setGroupLightsRGB(label: label, lights: scopedLights, rgb: rgb) }
                            )
                            .transition(.opacity.combined(with: .move(edge: .top)))
                        }
                    }
                }

                // Native Section Header + View Mode Toggle + Filter Pills
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 8) {
                        Text("ROOMS")
                            .font(WcFont.label)
                            .tracking(1.3)
                            .foregroundStyle(t.inkMuted)
                        Spacer()
                        let activeRoomCount = allRooms.filter { $0.onCount > 0 }.count
                        if activeRoomCount > 0 {
                            Text("\(activeRoomCount) ACTIVE")
                                .font(WcFont.label)
                                .tracking(0.8)
                                .foregroundStyle(t.amber)
                        }
                        HStack(spacing: 2) {
                            ForEach([("list", "List"), ("gestures", "Gestures")], id: \.0) { mode, label in
                                let sel = viewMode == mode
                                Button {
                                    Haptics.selection()
                                    viewMode = mode
                                } label: {
                                    Text(label)
                                        .font(WcFont.semiBold(11))
                                        .foregroundStyle(sel ? t.onLights : t.inkMuted)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 5)
                                        .background(Capsule().fill(sel ? t.amber : Color.clear))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(2)
                        .background(Capsule().fill(t.surface))
                        .overlay(Capsule().strokeBorder(t.border, lineWidth: 1))
                    }
                    .padding(.horizontal, 4)

                    filterBar(totalOn: totalOn, totalCount: totalCount)
                }
                .padding(.top, 4)

                FixtureRolesAndWledCardView(lights: app.allIndividualLights)

                // Room Cards Grid or Gesture Pads
                if filteredRooms.isEmpty {
                    EmptyStateCard(
                        symbol: selectedFilter == "on" ? "lightbulb.slash" : "lightbulb",
                        title: selectedFilter == "on" ? "All Lights Are Off" : "No Lights Found",
                        message: selectedFilter == "on"
                            ? "Switch the filter to All to browse and control every room."
                            : "No light entities are currently available from Home Assistant.",
                        actionTitle: selectedFilter == "on" ? "Show All Lights" : nil,
                        action: selectedFilter == "on" ? { selectedFilter = "all" } : nil
                    )
                } else if viewMode == "gestures" {
                    VStack(alignment: .leading, spacing: 10) {
                        LightFadeBarView(fadeSec: $fadeSec)

                        if anyKelvin {
                            let unpinnedLitKelvin = filteredRooms
                                .filter { !pinnedRoomIds.contains($0.id) }
                                .flatMap(\.lights)
                                .filter { $0.isOn && $0.available && DomainHelpers.lightSupportsColorTemp($0) }
                            CircadianLightingCardView(
                                entities: app.visibleEntities,
                                areaOf: app.haState.areaOf,
                                homeTimeZone: app.haState.homeTimeZone,
                                litKelvinCount: unpinnedLitKelvin.count,
                                pinnedRoomCount: pinnedRoomIds.count,
                                fadeSec: fadeSec,
                                onApply: { target, applyFade in
                                    let bri = min(255, max(1, Int((Double(target.brightnessPct) / 100.0 * 255.0).rounded())))
                                    app.sendLightCall(
                                        service: "turn_on",
                                        lights: unpinnedLitKelvin,
                                        data: [
                                            "color_temp_kelvin": .int(Int64(target.kelvin)),
                                            "brightness": .int(Int64(bri)),
                                        ],
                                        transitionSec: applyFade
                                    )
                                },
                                onClearPins: { pinnedRoomIds.removeAll() }
                            )
                        }

                        Text(anyKelvin ? "Tap · ↔ Dim · ↕ Warmth · Hold" : "Tap · ↔ Dim · Hold Details")
                            .font(WcFont.medium(11))
                            .foregroundStyle(t.inkDim)
                            .padding(.horizontal, 4)

                        LazyVGrid(
                            columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)],
                            spacing: 12
                        ) {
                            ForEach(filteredRooms) { room in
                                LightGesturePadView(
                                    title: room.name,
                                    lights: room.lights,
                                    isPinnedManual: pinnedRoomIds.contains(room.id),
                                    fadeSec: fadeSec,
                                    onTapToggle: {
                                        let turnOff = room.lights.contains(where: \.isOn)
                                        let targets = turnOff ? room.lights.filter(\.isOn) : room.lights
                                        app.sendLightCall(service: turnOff ? "turn_off" : "turn_on", lights: targets, transitionSec: fadeSec)
                                    },
                                    onCommitBrightness: { pct in
                                        pinnedRoomIds.insert(room.id)
                                        let dimmable = room.lights.filter { DomainHelpers.lightSupportsBrightness($0) }
                                        let bri = min(255, max(1, Int((Double(pct) / 100.0 * 255.0).rounded())))
                                        app.sendLightCall(
                                            service: "turn_on",
                                            lights: dimmable.isEmpty ? room.lights : dimmable,
                                            data: ["brightness": .int(Int64(bri))],
                                            transitionSec: fadeSec
                                        )
                                    },
                                    onCommitKelvin: { k in
                                        pinnedRoomIds.insert(room.id)
                                        let kLights = room.lights.filter { DomainHelpers.lightSupportsColorTemp($0) }
                                        app.sendLightCall(
                                            service: "turn_on",
                                            lights: kLights,
                                            data: ["color_temp_kelvin": .int(Int64(k))],
                                            transitionSec: fadeSec
                                        )
                                    },
                                    onLongPressDetails: { sheetRoom = room },
                                    onUnpin: { pinnedRoomIds.remove(room.id) }
                                )
                            }
                        }
                    }
                } else {
                    LazyVGrid(
                        columns: [GridItem(.adaptive(minimum: 320, maximum: 540), spacing: 14)],
                        spacing: 14
                    ) {
                        ForEach(filteredRooms) { room in
                            let since = DomainHelpers.formatLightSince(room.lights)
                            let sub: String = {
                                if room.onCount > 0, let since { return "\(room.onCount) of \(room.lights.count) on · \(since)" }
                                if room.onCount > 0 { return "\(room.onCount) of \(room.lights.count) on" }
                                return "All off · \(room.lights.count)"
                            }()
                            RoomLightsControlCard(
                                title: room.name,
                                subtitle: sub,
                                roomName: room.name,
                                lights: room.lights,
                                expanded: Binding(
                                    get: { expandedRoomIds.contains(room.id) },
                                    set: { isExp in
                                        if isExp { expandedRoomIds.insert(room.id) }
                                        else { expandedRoomIds.remove(room.id) }
                                    }
                                )
                            )
                        }
                    }
                }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 90)
        }
        .sheet(item: $sheetRoom) { room in
            RoomLightsSheet(title: room.name, roomName: room.name, lights: room.lights, haScenes: haScenes)
        }
    }

    private func filterBar(totalOn: Int, totalCount: Int) -> some View {
        HStack(spacing: 8) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    filterPill("All (\(totalCount))", selected: selectedFilter == "all") { selectedFilter = "all" }
                    filterPill("On (\(totalOn))", selected: selectedFilter == "on", dot: totalOn > 0) { selectedFilter = "on" }
                    if floors.count > 1 {
                        ForEach(floors, id: \.self) { fl in
                            let flOn = allRooms.filter { $0.floor == fl }.reduce(0) { $0 + $1.onCount }
                            filterPill(flOn > 0 ? "\(fl) · \(flOn)" : fl, selected: selectedFilter == fl, dot: flOn > 0) { selectedFilter = fl }
                        }
                    }
                }
            }
            TabSortPill(mode: sortMode) { app.toggleSortMode(for: "lights") }
        }
    }

    private func filterPill(_ label: String, selected: Bool, dot: Bool = false, action: @escaping () -> Void) -> some View {
        return Button {
            Haptics.selection()
            action()
        } label: {
            HStack(spacing: 6) {
                if dot {
                    Circle()
                        .fill(t.amber)
                        .frame(width: 6, height: 6)
                }
                Text(label)
                    .font(WcFont.semiBold(12.5))
                    .foregroundStyle(selected ? t.amber : t.inkMuted)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 7)
            .background(Capsule().fill(selected ? t.amber.opacity(t.isDark ? 0.20 : 0.14) : t.surface))
            .overlay(Capsule().strokeBorder(selected ? t.amber.opacity(0.45) : t.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Gesture Pads, Fade Bar & Circadian Curve

private struct LightFadeBarView: View {
    @Environment(\.wcTokens) private var t
    @Binding var fadeSec: Int

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                HStack(spacing: 4) {
                    Image(systemName: "clock")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(t.inkMuted)
                    Text("FADE")
                        .font(WcFont.label)
                        .tracking(1.1)
                        .foregroundStyle(t.inkMuted)
                }
                .padding(.trailing, 2)

                ForEach(LightDynamics.fadePresetsSec, id: \.self) { sec in
                    let sel = sec == fadeSec
                    Button {
                        Haptics.selection()
                        fadeSec = sec
                    } label: {
                        Text(LightDynamics.fadeLabel(seconds: sec))
                            .font(WcFont.semiBold(12))
                            .foregroundStyle(sel ? t.onLights : t.inkMuted)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(Capsule().fill(sel ? t.amber : t.surface))
                            .overlay(Capsule().strokeBorder(sel ? t.amber : t.border, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }
}

private struct CircadianLightingCardView: View {
    @Environment(\.wcTokens) private var t
    let entities: [String: Entity]
    let areaOf: [String: String]
    let homeTimeZone: TimeZone
    let litKelvinCount: Int
    let pinnedRoomCount: Int
    let fadeSec: Int
    let onApply: (LightDynamics.CircadianTarget, Int) -> Void
    let onClearPins: () -> Void

    private func currentHourFloat() -> Double {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = homeTimeZone
        let comps = cal.dateComponents([.hour, .minute], from: Date())
        return Double(comps.hour ?? 12) + Double(comps.minute ?? 0) / 60.0
    }

    var body: some View {
        let hourFloat = currentHourFloat()
        let indoorLux = LightDynamics.resolveIndoorLux(areaId: nil, entities: entities, areaOf: areaOf)
        let target = LightDynamics.circadianTarget(hourFloat: hourFloat, indoorLux: indoorLux)
        let markerTint = CohesiveLightStyle.kelvinColor(target.kelvin)
        let appliedFade = fadeSec > 0 ? fadeSec : 10

        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .fill(markerTint.opacity(t.isDark ? 0.22 : 0.20))
                        .frame(width: 36, height: 36)
                        .overlay {
                            Image(systemName: "sun.max.fill")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(CohesiveLightStyle.iconTint(tokens: t, lampTint: markerTint))
                        }
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Circadian · \(target.phaseLabel)")
                            .font(WcFont.semiBold(14.5))
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                        let luxPart: String = {
                            guard let lx = target.sourceLux else { return "" }
                            let lxInt = Int(lx.rounded())
                            return target.daylightDimDeltaPct < 0 ? " · \(lxInt) lx (\(target.daylightDimDeltaPct)%)" : " · \(lxInt) lx"
                        }()
                        Text("\(target.kelvin)K \(LightDynamics.kelvinLabel(target.kelvin)) · \(target.brightnessPct)%\(luxPart)")
                            .font(WcFont.regular(12))
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                    Button {
                        Haptics.light()
                        onApply(target, appliedFade)
                    } label: {
                        Text(litKelvinCount > 0 ? "Match (\(LightDynamics.fadeLabel(seconds: appliedFade)))" : "None lit")
                            .font(WcFont.semiBold(11.5))
                            .foregroundStyle(litKelvinCount > 0 ? t.onLights : t.inkDim)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(Capsule().fill(litKelvinCount > 0 ? t.amber : t.sunken))
                    }
                    .buttonStyle(.plain)
                    .disabled(litKelvinCount == 0)
                }

                GeometryReader { geo in
                    let w = max(geo.size.width, 1)
                    let h = max(geo.size.height, 1)
                    let padY: CGFloat = 6
                    let usableH = max(h - padY * 2, 4)
                    let steps = 48
                    let curX = CGFloat(min(max(hourFloat / 24.0, 0), 1)) * w
                    let curFrac = CGFloat(min(max(Double(target.kelvin - 2200) / 2800.0, 0), 1))
                    let curY = padY + (1 - curFrac) * usableH

                    ZStack {
                        Path { p in
                            for i in 0...steps {
                                let hr = (Double(i) / Double(steps)) * 24.0
                                let pt = LightDynamics.circadianTarget(hourFloat: hr, indoorLux: nil)
                                let x = (CGFloat(i) / CGFloat(steps)) * w
                                let frac = CGFloat(min(max(Double(pt.kelvin - 2200) / 2800.0, 0), 1))
                                let y = padY + (1 - frac) * usableH
                                if i == 0 { p.move(to: CGPoint(x: x, y: y)) }
                                else { p.addLine(to: CGPoint(x: x, y: y)) }
                            }
                        }
                        .stroke(
                            LinearGradient(
                                colors: [
                                    CohesiveLightStyle.kelvinColor(2200),
                                    CohesiveLightStyle.kelvinColor(3100),
                                    CohesiveLightStyle.kelvinColor(5000),
                                    CohesiveLightStyle.kelvinColor(3400),
                                    CohesiveLightStyle.kelvinColor(2200),
                                ],
                                startPoint: .leading,
                                endPoint: .trailing
                            ),
                            style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round)
                        )

                        Circle()
                            .fill(t.surface)
                            .frame(width: 13, height: 13)
                            .position(x: curX, y: curY)
                        Circle()
                            .fill(markerTint)
                            .frame(width: 9, height: 9)
                            .position(x: curX, y: curY)
                    }
                }
                .frame(height: 34)
                .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(t.sunken))
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

                if pinnedRoomCount > 0 {
                    HStack {
                        Text("\(pinnedRoomCount) \(pinnedRoomCount == 1 ? "room" : "rooms") manually pinned (skipped by Match)")
                            .font(WcFont.medium(11))
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(1)
                        Spacer()
                        Button("Unpin all") {
                            Haptics.selection()
                            onClearPins()
                        }
                        .font(WcFont.semiBold(11))
                        .foregroundStyle(t.accent)
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }
}

private struct LightGesturePadView: View {
    @Environment(\.wcTokens) private var t

    let title: String
    let lights: [Entity]
    let isPinnedManual: Bool
    let fadeSec: Int
    let onTapToggle: () -> Void
    let onCommitBrightness: (Int) -> Void
    let onCommitKelvin: (Int) -> Void
    let onLongPressDetails: () -> Void
    let onUnpin: () -> Void

    @State private var draggingDim = false
    @State private var dragStartPct = 50
    @State private var livePct = 50
    @State private var draggingKelvin = false
    @State private var dragStartK = 3000
    @State private var liveK = 3000

    var body: some View {
        let anyOn = lights.contains(where: \.isOn)
        let anyAvail = lights.contains(where: \.available)
        let anyDim = lights.contains(where: { DomainHelpers.lightSupportsBrightness($0) })
        let kLights = lights.filter { DomainHelpers.lightSupportsColorTemp($0) }
        let supportsKelvin = !kLights.isEmpty
        let minK = kLights.compactMap { $0.int("min_color_temp_kelvin") }.max() ?? 2200
        let maxK = max(kLights.compactMap { $0.int("max_color_temp_kelvin") }.min() ?? 6500, minK + 100)
        let serverPct = DomainHelpers.lightAverageBrightnessPct(lights)
        let serverK: Int = {
            let ks = kLights.filter(\.isOn).compactMap { $0.int("color_temp_kelvin") }
            guard !ks.isEmpty else { return 3000 }
            return Int((Double(ks.reduce(0, +)) / Double(ks.count)).rounded())
        }()
        let activeTint = draggingKelvin ? CohesiveLightStyle.kelvinColor(liveK) : CohesiveLightStyle.averageTint(lights)
        let fillBase = activeTint ?? t.amber
        let shownPct = draggingDim ? livePct : (anyOn ? serverPct : 0)
        let shownFrac = CGFloat(min(max(Double(shownPct) / 100.0, 0), 1))
        let shape = RoundedRectangle(cornerRadius: 20, style: .continuous)

        let readout: String = {
            if draggingKelvin { return "\(liveK)K · \(LightDynamics.kelvinLabel(liveK))" }
            if draggingDim { return "\(livePct) % · \(LightDynamics.fadeLabel(seconds: fadeSec))" }
            if !anyAvail { return "Unavailable" }
            if !anyOn { return "Off" }
            if anyDim { return "\(serverPct) %" }
            return "On"
        }()

        GeometryReader { geo in
            let w = max(geo.size.width, 1)
            let h = max(geo.size.height, 1)
            ZStack(alignment: .leading) {
                if shownFrac > 0.005 {
                    Rectangle()
                        .fill(fillBase.opacity(t.isDark ? 0.30 : 0.24))
                        .frame(width: w * shownFrac)
                }

                HStack(spacing: 0) {
                    VStack(alignment: .leading) {
                        HStack(spacing: 6) {
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill((anyOn || draggingDim) ? fillBase.opacity(0.22) : t.sunken)
                                .frame(width: 32, height: 32)
                                .overlay {
                                    Image(systemName: (anyOn || draggingDim) ? "lightbulb.fill" : "lightbulb")
                                        .font(.system(size: 15, weight: .semibold))
                                        .foregroundStyle(CohesiveLightStyle.iconTint(tokens: t, lampTint: activeTint))
                                }
                            if isPinnedManual {
                                Button {
                                    Haptics.selection()
                                    onUnpin()
                                } label: {
                                    Text("Pinned")
                                        .font(WcFont.semiBold(9.5))
                                        .foregroundStyle(t.inkMuted)
                                        .padding(.horizontal, 7)
                                        .padding(.vertical, 2)
                                        .background(Capsule().fill(t.sunken.opacity(0.9)))
                                }
                                .buttonStyle(.plain)
                            }
                            Spacer(minLength: 0)
                        }
                        Spacer(minLength: 0)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(title)
                                .font(WcFont.semiBold(14))
                                .foregroundStyle(t.ink)
                                .lineLimit(1)
                            Text(readout)
                                .font(WcFont.medium(11.5))
                                .foregroundStyle((draggingDim || draggingKelvin || anyOn) ? t.ink.opacity(0.82) : t.inkMuted)
                                .lineLimit(1)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 12)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
                    .onTapGesture {
                        if anyAvail { onTapToggle() }
                    }
                    .onLongPressGesture(minimumDuration: 0.45) {
                        Haptics.medium()
                        onLongPressDetails()
                    }
                    .gesture(
                        DragGesture(minimumDistance: 12)
                            .onChanged { val in
                                guard anyAvail && anyDim else { return }
                                if !draggingDim {
                                    draggingDim = true
                                    dragStartPct = serverPct > 0 ? serverPct : 10
                                    livePct = dragStartPct
                                }
                                let next = LightDynamics.applyBrightnessDelta(
                                    startPct: dragStartPct,
                                    dragFraction: Double(val.translation.width / w)
                                )
                                if LightDynamics.crossedDetent(prevPct: livePct, nextPct: next) != nil {
                                    Haptics.selection()
                                }
                                livePct = next
                            }
                            .onEnded { _ in
                                guard draggingDim else { return }
                                let commit = livePct
                                draggingDim = false
                                onCommitBrightness(commit)
                            }
                    )

                    if supportsKelvin && anyAvail {
                        // Right-edge vertical warmth rail
                        Rectangle()
                            .fill(
                                LinearGradient(
                                    colors: [CohesiveLightStyle.kelvinColor(maxK), CohesiveLightStyle.kelvinColor(minK)],
                                    startPoint: .top,
                                    endPoint: .bottom
                                ).opacity(draggingKelvin ? 0.85 : 0.45)
                            )
                            .frame(width: 14)
                            .contentShape(Rectangle())
                            .gesture(
                                DragGesture(minimumDistance: 2)
                                    .onChanged { val in
                                        if !draggingKelvin {
                                            draggingKelvin = true
                                            dragStartK = serverK
                                            liveK = serverK
                                        }
                                        liveK = LightDynamics.applyKelvinDelta(
                                            startKelvin: dragStartK,
                                            upwardFraction: Double(-val.translation.height / h),
                                            minK: minK,
                                            maxK: maxK
                                        )
                                    }
                                    .onEnded { _ in
                                        guard draggingKelvin else { return }
                                        let commit = liveK
                                        draggingKelvin = false
                                        onCommitKelvin(commit)
                                    }
                            )
                    }
                }
            }
            .background(t.surface)
            .clipShape(shape)
            .overlay(
                shape.strokeBorder(
                    (draggingDim || draggingKelvin) ? fillBase : (anyOn ? fillBase.opacity(t.isDark ? 0.55 : 0.45) : t.border),
                    lineWidth: (draggingDim || draggingKelvin) ? 1.5 : 1
                )
            )
        }
        .frame(height: 118)
    }
}

// MARK: - Upgraded Standalone Light Control Card

struct LightEntityCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let entity: Entity

    @State private var expanded = false
    @State private var optimisticPresetId: String?

    var body: some View {
        let dimmable = DomainHelpers.lightSupportsBrightness(entity)
        let hasKelvin = DomainHelpers.lightSupportsColorTemp(entity)
        let hasColor = DomainHelpers.lightSupportsRGB(entity)
        let effects = entity.strings("effect_list")
        let hasExtras = hasKelvin || hasColor || !effects.isEmpty
        let pct = DomainHelpers.lightBrightnessPct(entity)
        let tint = CohesiveLightStyle.displayTint(entity)
        let iconFg = CohesiveLightStyle.iconTint(tokens: t, lampTint: tint)
        let since = DomainHelpers.formatLightSince([entity])
        let pinned = app.config.entities.pinnedFavorites.contains(entity.id)
        let matched = DomainHelpers.matchLightScenePreset([entity])
        let activePresetId = matched ?? (entity.isOn ? optimisticPresetId : nil)

        WcCard(padding: 18, cornerRadius: 24) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 12) {
                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                        .fill(entity.isOn ? (tint ?? CohesiveLightStyle.defaultWarmTint).opacity(0.16) : t.sunken)
                        .frame(width: 42, height: 42)
                        .overlay {
                            Image(systemName: entity.isOn ? "lightbulb.fill" : "lightbulb")
                                .font(.system(size: 18, weight: .semibold))
                                .foregroundStyle(iconFg)
                        }

                    VStack(alignment: .leading, spacing: 2) {
                        Text(entity.name)
                            .font(WcFont.semiBold(16))
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                        Text(statusSubtitle(since: since))
                            .font(WcFont.regular(12.5))
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(1)
                    }

                    Spacer(minLength: 4)

                    if hasExtras {
                        LightPaletteCircleButton(active: expanded, lampTint: tint, size: 40) {
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) { expanded.toggle() }
                        }
                    }

                    LightPowerSquircleButton(isOn: entity.isOn, enabled: entity.available, size: 42, cornerRadius: 13) {
                        app.toggleEntity(entity)
                    }
                }

                if dimmable {
                    HStack(spacing: 8) {
                        BrightnessTouchBar(
                            isOn: entity.isOn,
                            percent: pct,
                            available: entity.available,
                            tintColor: tint,
                            barHeight: 40,
                            cornerRadius: 12
                        ) { newPct in
                            app.setLightBrightness(entity, pct: newPct)
                        }
                        if hasExtras {
                            LightExpandSquareButton(expanded: expanded, size: 40, cornerRadius: 12) {
                                withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) { expanded.toggle() }
                            }
                        }
                    }
                    .padding(.top, 14)
                }

                if expanded && hasExtras {
                    VStack(alignment: .leading, spacing: 0) {
                        if hasKelvin || hasColor {
                            LightSceneSwatchStrip(
                                activePresetId: activePresetId,
                                onSelectPreset: { preset in
                                    optimisticPresetId = preset.id
                                    if let payload = DomainHelpers.lightPresetPayload(for: entity, preset: preset) {
                                        app.setLightData(entity, data: payload)
                                    }
                                },
                                onCanvas: false
                            )
                            .padding(.top, 14)
                        }
                        LightTuneDrawerView(
                            hasKelvin: hasKelvin,
                            hasColor: hasColor,
                            currentKelvin: entity.int("color_temp_kelvin") ?? 3000,
                            minKelvin: entity.int("min_color_temp_kelvin") ?? 2200,
                            maxKelvin: entity.int("max_color_temp_kelvin") ?? 6500,
                            currentRgb: DomainHelpers.lightRGB(entity),
                            effects: effects,
                            currentEffect: entity.str("effect"),
                            onKelvin: { k in app.setLightData(entity, data: ["color_temp_kelvin": .int(Int64(k))]) },
                            onRgb: { rgb in app.setLightData(entity, data: ["rgb_color": .array(rgb.map { .int(Int64($0)) })]) },
                            onEffect: { eff in app.setLightData(entity, data: ["effect": .string(eff)]) }
                        )
                    }
                    .transition(.opacity.combined(with: .move(edge: .top)))
                }
            }
        }
        .contextMenu {
            Button {
                app.togglePinnedFavorite(entity.id)
            } label: {
                Label(pinned ? "Unpin from Overview" : "Pin to Overview", systemImage: pinned ? "star.slash" : "star")
            }
        }
    }

    private func statusSubtitle(since: String?) -> String {
        if !entity.available { return "Unavailable" }
        if !entity.isOn { return "Off" }
        if let since { return "On · \(since)" }
        return "On"
    }
}

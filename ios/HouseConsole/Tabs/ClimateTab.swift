import SwiftUI
import HouseCore

/// Climate zones tab matching Android `Climate.kt` with Recent / A–Z sort, target temp steppers,
/// HVAC modes, fan modes, and preset chips.
struct ClimateTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.horizontalSizeClass) private var hSizeClass

    private var sortMode: TabSortMode {
        app.sortMode(for: "climate")
    }

    private var sortedClimates: [Entity] {
        TabSort.sortByMode(
            app.houseClimates,
            mode: sortMode,
            nameOf: \.name,
            lastUsedSecOf: { entity in
                TabSort.effectiveLastUsedSec(
                    entity: entity,
                    localTouches: app.recencyTouches,
                    historyTimes: app.recencyHistoryTimes
                )
            }
        )
    }

    private var indoorZoneClimates: [Entity] {
        app.houseClimates.filter { !ClimateIntelligence.isWaterOrPoolClimate($0, config: app.config) }
    }

    private var activeCount: Int {
        indoorZoneClimates.filter { $0.available && $0.state != "off" }.count
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if !sortedClimates.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 10) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(activeCount == 0 ? "All zones off" : "\(activeCount) of \(indoorZoneClimates.count) active")
                                    .font(WcFont.bodyMedium)
                                    .foregroundStyle(t.ink)
                                    .lineLimit(1)
                                if let indoorC = app.indoorAverageTempC {
                                    Text("Indoor average \(HouseUnits.formatCanonicalTempC(indoorC, prefs: app.unitPrefs, decimals: app.unitPrefs.isFahrenheit ? 0 : 1, includeUnit: true))")
                                        .font(WcFont.bodySm)
                                        .foregroundStyle(t.inkMuted)
                                        .lineLimit(1)
                                }
                            }
                            Spacer(minLength: 6)
                            TabSortPill(mode: sortMode) {
                                app.toggleSortMode(for: "climate")
                            }
                        }
                        if activeCount > 0 {
                            WcFlowLayout(spacing: 8, lineSpacing: 8) {
                                WcChip("All Off", symbol: "power", active: true, activeColor: t.accent) {
                                    app.turnOffAllClimates()
                                }
                            }
                        }
                    }
                }

                if let advice = app.tariffClimateAdvice, !app.visibleMouldRisks.isEmpty, hSizeClass == .regular {
                    HStack(alignment: .top, spacing: 12) {
                        TariffClimateAdvisorCard(advice: advice)
                        MouldRiskStripCard(risks: app.visibleMouldRisks)
                    }
                } else {
                    if let advice = app.tariffClimateAdvice {
                        TariffClimateAdvisorCard(advice: advice)
                    }
                    if !app.visibleMouldRisks.isEmpty {
                        MouldRiskStripCard(risks: app.visibleMouldRisks)
                    }
                }

                if sortedClimates.isEmpty {
                    EmptyStateCard(
                        symbol: "thermometer.snowflake",
                        title: "No Climate Zones Found",
                        message: "Home Assistant climate entities (AC, thermostats, heaters) will appear here automatically."
                    )
                } else {
                    LazyVGrid(
                        columns: [GridItem(.adaptive(minimum: 310, maximum: 520), spacing: 12)],
                        spacing: 12
                    ) {
                        ForEach(sortedClimates) { climate in
                            ClimateEntityCard(entity: climate)
                        }
                    }
                }

                if !app.virtualThermostats.isEmpty {
                    WcSectionHeader("Virtual Thermostats", subtitle: "Smart plug + room sensor hysteresis")
                    LazyVGrid(
                        columns: [GridItem(.adaptive(minimum: 310, maximum: 520), spacing: 12)],
                        spacing: 12
                    ) {
                        ForEach(app.virtualThermostats) { vt in
                            VirtualThermostatCard(state: vt)
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 90)
        }
    }
}

// MARK: - Reusable Thermostat Bento Card

struct ClimateEntityCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let entity: Entity

    @State private var tempDraft: Double?

    private var isActive: Bool {
        entity.available && entity.state != "off"
    }

    private var hvacAction: String {
        (entity.str("hvac_action") ?? entity.state).lowercased()
    }

    private var accentColor: Color {
        switch hvacAction {
        case "cooling", "cool": return WcTokens.skyHex
        case "heating", "heat": return t.amber
        case "drying", "dry": return Color(hex: 0x6C5CE0)
        case "fan", "fan_only": return t.accent2
        case "heat_cool", "auto": return t.accent
        default: return isActive ? t.accent : t.inkMuted
        }
    }

    var body: some View {
        let minT = entity.double("min_temp") ?? climUnit.min
        let maxT = max(entity.double("max_temp") ?? climUnit.max, minT + 1.0)
        let currentTemp = entity.double("current_temperature")
        let targetTemp = entity.double("temperature") ?? 22.0
        let humidity = entity.double("current_humidity")
        let hvacModes = entity.strings("hvac_modes")
        let fanModes = entity.strings("fan_modes")
        let activeFan = entity.str("fan_mode")
        let presets = entity.strings("preset_modes")
        let activePreset = entity.str("preset_mode")
        let shownTarget = tempDraft ?? targetTemp
        let activeOv = app.activeClimateOverride(for: entity.id)
        let haTimerId = ClimateIntelligence.timerFor(climateId: entity.id, entities: app.haState.entities)
        let haTimerEntity = haTimerId.flatMap { app.haState.entities[$0] }
        let hasHaTimer = haTimerId != nil && haTimerEntity != nil && haTimerEntity?.available == true &&
            (haTimerEntity?.state.lowercased() == "active" || haTimerEntity?.state.lowercased() == "paused")
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let supportsDry = ClimateIntelligence.supportsMode(entity, mode: "dry")

        WcCard(padding: 18, cornerRadius: 22, activeTint: isActive ? accentColor : nil) {
            VStack(alignment: .leading, spacing: 14) {
                // Header: name + state badge + current reading
                HStack(alignment: .top, spacing: 12) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(entity.name)
                            .font(WcFont.title)
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                        HStack(spacing: 8) {
                            StatusBadge(
                                text: Self.modeLabel(hvacAction).uppercased(),
                                color: isActive ? accentColor : t.inkDim
                            )
                            if let hum = humidity {
                                Text("\(Int(hum.rounded()))% RH")
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkMuted)
                            }
                        }
                    }

                    Spacer()

                    if let cur = currentTemp {
                        VStack(alignment: .trailing, spacing: 1) {
                            Text(String(format: "%.1f°", cur))
                                .font(WcFont.headlineSm)
                                .foregroundStyle(t.ink)
                            Text("CURRENT")
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkDim)
                        }
                    }
                }

                if let ov = activeOv {
                    let ovColor = Self.overrideColor(ov.kind, fallback: accentColor, amber: t.amber, green: t.accent2)
                    let rem = ClimateIntelligence.formatRemaining(untilMs: ov.untilMs, nowMs: nowMs)
                    let revClock = ClimateIntelligence.formatClockHm(epochMs: ov.untilMs)
                    let restoreDesc: String = {
                        if ov.restoreMode == "off" { return "Turns off at \(revClock)" }
                        let rt = ov.restoreTemp.map { String(format: " %.1f°", $0) } ?? ""
                        return "Reverts to \(Self.modeLabel(ov.restoreMode))\(rt) at \(revClock)"
                    }()
                    let isAutoOff = ov.kind == ClimateIntelligence.kindAutoOff
                    let headlineText = isAutoOff
                        ? "Turns off in \(rem)"
                        : "\(ov.label.isEmpty ? ov.kind.capitalized : ov.label) · \(rem) left"
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 8) {
                            Image(systemName: "timer")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(ovColor)
                            VStack(alignment: .leading, spacing: 1) {
                                Text(headlineText)
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(t.ink)
                                    .lineLimit(1)
                                Text(restoreDesc)
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkMuted)
                                    .lineLimit(1)
                            }
                            Spacer(minLength: 0)
                        }
                        WcFlowLayout(spacing: 6, lineSpacing: 6) {
                            Button("+30m") {
                                app.extendClimateOverride(entity.id, addMinutes: 30)
                            }
                            .font(WcFont.micro)
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Capsule().fill(t.surface))
                            .overlay(Capsule().strokeBorder(t.border, lineWidth: 1))
                            .buttonStyle(.plain)

                            Button(isAutoOff ? "Cancel" : "Revert") {
                                app.cancelClimateOverride(entity.id)
                            }
                            .font(WcFont.micro)
                            .foregroundStyle(.white)
                            .lineLimit(1)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Capsule().fill(ovColor))
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 9)
                    .background(
                        RoundedRectangle(cornerRadius: 13, style: .continuous)
                            .fill(ovColor.opacity(t.isDark ? 0.16 : 0.10))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 13, style: .continuous)
                            .strokeBorder(ovColor.opacity(t.isDark ? 0.36 : 0.26), lineWidth: 1)
                    )
                }

                if hasHaTimer, let timerId = haTimerId, let timerEntity = haTimerEntity {
                    ClimateAutoOffTimerBannerView(
                        timerId: timerId,
                        timerEntity: timerEntity,
                        accentColor: isActive ? accentColor : t.amber
                    ) {
                        app.cancelClimateTimer(timerId)
                    }
                }

                // Target temperature stepper + slider
                if entity.double("temperature") != nil {
                    let climUnit = HouseUnits.climateMinMaxStep(entity, haDefaultIsF: app.haState.homeUnitSystem.isFahrenheit)
                    let stepVal = climUnit.step
                    let minBound = min(minT, climUnit.min)
                    let maxBound = max(maxT, climUnit.max)
                    let stepFmt = stepVal >= 1.0 ? "\(Int(shownTarget.rounded()))°" : String(format: "%.1f°", shownTarget)
                    VStack(spacing: 8) {
                        HStack {
                            Button {
                                let next = max(minBound, shownTarget - stepVal)
                                app.setClimateTemp(entity, temp: next)
                            } label: {
                                Image(systemName: "minus")
                                    .font(.system(size: 16, weight: .bold))
                                    .foregroundStyle(t.ink)
                                    .frame(width: 42, height: 42)
                                    .background(Circle().fill(t.sunken))
                                    .overlay(Circle().strokeBorder(t.border, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                            .disabled(!entity.available)

                            Spacer()

                            VStack(spacing: 1) {
                                Text(stepFmt)
                                    .font(WcFont.headlineLg)
                                    .monospacedDigit()
                                    .foregroundStyle(isActive ? accentColor : t.ink)
                                Text("TARGET")
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkDim)
                            }

                            Spacer()

                            Button {
                                let next = min(maxBound, shownTarget + stepVal)
                                app.setClimateTemp(entity, temp: next)
                            } label: {
                                Image(systemName: "plus")
                                    .font(.system(size: 16, weight: .bold))
                                    .foregroundStyle(t.ink)
                                    .frame(width: 42, height: 42)
                                    .background(Circle().fill(t.sunken))
                                    .overlay(Circle().strokeBorder(t.border, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                            .disabled(!entity.available)
                        }

                        Slider(
                            value: Binding(
                                get: { min(max(tempDraft ?? targetTemp, minBound), maxBound) },
                                set: { tempDraft = ($0 / stepVal).rounded() * stepVal }
                            ),
                            in: minBound...maxBound,
                            step: stepVal,
                            onEditingChanged: { editing in
                                if !editing, let committed = tempDraft {
                                    tempDraft = nil
                                    app.setClimateTemp(entity, temp: committed)
                                }
                            }
                        )
                        .tint(accentColor)
                        .disabled(!entity.available)
                    }
                }

                // HVAC Modes
                if !hvacModes.isEmpty {
                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        ForEach(hvacModes, id: \.self) { mode in
                            let selected = entity.state.lowercased() == mode.lowercased()
                            WcChip(
                                Self.modeLabel(mode),
                                symbol: Self.modeSymbol(mode),
                                active: selected,
                                activeColor: Self.modeColor(mode, fallback: t.accent, amber: t.amber, green: t.accent2)
                            ) {
                                app.setClimateMode(entity, mode: mode)
                            }
                        }
                    }
                }

                // Fan Modes
                if !fanModes.isEmpty && isActive {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("FAN")
                            .font(WcFont.label)
                            .tracking(0.8)
                            .foregroundStyle(t.inkDim)
                        WcFlowLayout(spacing: 6, lineSpacing: 6) {
                            ForEach(fanModes, id: \.self) { fm in
                                WcChip(
                                    fm.replacingOccurrences(of: "_", with: " ").capitalized,
                                    active: fm.lowercased() == activeFan?.lowercased(),
                                    activeColor: accentColor
                                ) {
                                    app.setClimateFanMode(entity, fanMode: fm)
                                }
                            }
                        }
                    }
                }

                // Preset Modes
                if !presets.isEmpty && isActive {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("PRESET")
                            .font(WcFont.label)
                            .tracking(0.8)
                            .foregroundStyle(t.inkDim)
                        WcFlowLayout(spacing: 6, lineSpacing: 6) {
                            ForEach(presets, id: \.self) { preset in
                                WcChip(
                                    preset.replacingOccurrences(of: "_", with: " ").capitalized,
                                    active: preset.lowercased() == activePreset?.lowercased(),
                                    activeColor: accentColor
                                ) {
                                    app.setClimatePreset(entity, preset: preset)
                                }
                            }
                        }
                    }
                }

                // Quick Timed Boost / Auto-Off / Eco / Dry Overrides
                let ovDurMin: Int = activeOv.map { Int(($0.untilMs - $0.startedAtMs) / 60_000) } ?? 0
                VStack(alignment: .leading, spacing: 6) {
                    Text("QUICK BOOST & AUTO-OFF")
                        .font(WcFont.label)
                        .tracking(0.8)
                        .foregroundStyle(t.inkDim)
                    WcFlowLayout(spacing: 6, lineSpacing: 6) {
                        WcChip(
                            "Boost 1h",
                            symbol: "bolt.fill",
                            active: activeOv?.kind == ClimateIntelligence.kindBoost,
                            activeColor: accentColor
                        ) {
                            app.startClimateOverride(entity, kind: ClimateIntelligence.kindBoost, durationMinutes: 60)
                        }
                        WcChip(
                            "Auto-Off 1h",
                            symbol: "timer",
                            active: activeOv?.kind == ClimateIntelligence.kindAutoOff && ovDurMin <= 65,
                            activeColor: t.accent
                        ) {
                            app.startClimateOverride(entity, kind: ClimateIntelligence.kindAutoOff, durationMinutes: 60)
                        }
                        WcChip(
                            "2h",
                            active: activeOv?.kind == ClimateIntelligence.kindAutoOff && abs(ovDurMin - 120) <= 5,
                            activeColor: t.accent
                        ) {
                            app.startClimateOverride(entity, kind: ClimateIntelligence.kindAutoOff, durationMinutes: 120)
                        }
                        WcChip(
                            "4h",
                            active: activeOv?.kind == ClimateIntelligence.kindAutoOff && ovDurMin >= 230,
                            activeColor: t.accent
                        ) {
                            app.startClimateOverride(entity, kind: ClimateIntelligence.kindAutoOff, durationMinutes: 240)
                        }
                        WcChip(
                            "Eco 2h",
                            symbol: "leaf.fill",
                            active: activeOv?.kind == ClimateIntelligence.kindEco,
                            activeColor: t.accent2
                        ) {
                            app.startClimateOverride(entity, kind: ClimateIntelligence.kindEco, durationMinutes: 120)
                        }
                        if supportsDry {
                            WcChip(
                                "Dry 1h",
                                symbol: "drop.fill",
                                active: activeOv?.kind == ClimateIntelligence.kindDry,
                                activeColor: Color(hex: 0x14B8A6)
                            ) {
                                app.startClimateOverride(entity, kind: ClimateIntelligence.kindDry, durationMinutes: 60)
                            }
                        }
                    }
                }
            }
        }
    }

    private static func overrideColor(_ kind: String, fallback: Color, amber: Color, green: Color) -> Color {
        switch kind {
        case ClimateIntelligence.kindPeakShift: return amber
        case ClimateIntelligence.kindPrecondition, ClimateIntelligence.kindEco: return green
        case ClimateIntelligence.kindDry: return Color(hex: 0x14B8A6)
        default: return fallback
        }
    }

    private static func modeLabel(_ raw: String) -> String {
        switch raw.lowercased() {
        case "heat_cool": return "Auto"
        case "fan_only": return "Fan"
        case "off": return "Off"
        default: return raw.replacingOccurrences(of: "_", with: " ").capitalized
        }
    }

    private static func modeSymbol(_ raw: String) -> String {
        switch raw.lowercased() {
        case "cool": return "snowflake"
        case "heat": return "flame.fill"
        case "dry": return "drop.fill"
        case "fan_only": return "fan.fill"
        case "heat_cool", "auto": return "arrow.triangle.2.circlepath"
        case "off": return "power"
        default: return "thermometer.medium"
        }
    }

    private static func modeColor(_ raw: String, fallback: Color, amber: Color, green: Color) -> Color {
        switch raw.lowercased() {
        case "cool": return WcTokens.skyHex
        case "heat": return amber
        case "dry": return Color(hex: 0x6C5CE0)
        case "fan_only": return green
        case "off": return Color(hex: 0x52565E)
        default: return fallback
        }
    }
}

// MARK: - Live Home Assistant Auto-Off Timer Banner

private struct ClimateAutoOffTimerBannerView: View {
    @Environment(\.wcTokens) private var t

    let timerId: String
    let timerEntity: Entity
    let accentColor: Color
    let onCancel: () -> Void

    var body: some View {
        let isActive = timerEntity.state.lowercased() == "active"
        if isActive {
            TimelineView(.periodic(from: .now, by: 1.0)) { ctx in
                bannerContent(nowMs: Int64(ctx.date.timeIntervalSince1970 * 1000))
            }
        } else {
            bannerContent(nowMs: Int64(Date().timeIntervalSince1970 * 1000))
        }
    }

    @ViewBuilder
    private func bannerContent(nowMs: Int64) -> some View {
        if let info = ClimateIntelligence.autoOffTimerInfoForEntity(timerId: timerId, entity: timerEntity, nowMs: nowMs) {
            let tint = info.paused ? t.inkMuted : accentColor
            let rem = ClimateIntelligence.formatAutoOffRemaining(info.remainingSec)
            let headline = info.paused ? "Auto-off paused · \(rem) left" : "Turns off in \(rem)"
            let sub: String? = info.finishesAtMs.map { "Turns off at \(ClimateIntelligence.formatClockHm(epochMs: $0))" }

            HStack(spacing: 8) {
                Image(systemName: "timer")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(tint)
                VStack(alignment: .leading, spacing: 1) {
                    Text(headline)
                        .font(WcFont.bodySmSemi)
                        .monospacedDigit()
                        .foregroundStyle(t.ink)
                        .lineLimit(1)
                    if let sub {
                        Text(sub)
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 4)
                Button("Cancel") {
                    onCancel()
                }
                .font(WcFont.micro)
                .foregroundStyle(.white)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(Capsule().fill(tint))
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background(
                RoundedRectangle(cornerRadius: 13, style: .continuous)
                    .fill(tint.opacity(t.isDark ? 0.16 : 0.10))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 13, style: .continuous)
                    .strokeBorder(tint.opacity(t.isDark ? 0.36 : 0.26), lineWidth: 1)
            )
        }
    }
}

// MARK: - Tariff & Solar Climate Advisor Card

struct TariffClimateAdvisorCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let advice: ClimateIntelligence.TariffClimateAdvice
    @State private var showRulesSheet = false

    private var accent: Color {
        switch advice.kind {
        case .peakShift, .freePreheat: return t.amber
        case .solarPrecool, .solarPreheat: return t.accent2
        case .freePrecool: return WcTokens.skyHex
        }
    }

    private var symbol: String {
        switch advice.kind {
        case .peakShift: return "bolt.fill"
        case .solarPrecool, .solarPreheat: return "sun.max.fill"
        case .freePrecool, .freePreheat: return "clock.arrow.circlepath"
        }
    }

    var body: some View {
        let tc = app.config.entities.tariffClimate
        let autoEnabled = advice.isPeakShift ? tc.autoPeakShift : tc.autoPrecondition
        let autoLabel = advice.isPeakShift ? "Auto-shift on Peak" : "Auto pre-condition"

        WcCard(padding: 16, cornerRadius: 20, activeTint: accent) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .center, spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(accent.opacity(t.isDark ? 0.18 : 0.12))
                            .frame(width: 38, height: 38)
                        Image(systemName: symbol)
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(accent)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(advice.badge)
                            .font(WcFont.micro)
                            .tracking(0.8)
                            .foregroundStyle(accent)
                        Text(advice.title)
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                            .lineLimit(2)
                        Text(advice.detail)
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(2)
                    }
                    Spacer(minLength: 6)
                    Button {
                        if advice.alreadyApplied {
                            app.revertTariffClimateAdvice(advice)
                        } else {
                            app.applyTariffClimateAdvice(advice)
                        }
                    } label: {
                        Text(advice.actionLabel)
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(advice.alreadyApplied ? accent : .white)
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: false)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(Capsule().fill(advice.alreadyApplied ? t.sunken : accent))
                            .overlay(
                                Capsule().strokeBorder(advice.alreadyApplied ? accent.opacity(0.45) : .clear, lineWidth: 1)
                            )
                    }
                    .buttonStyle(.plain)
                }

                if app.activeAccessPolicy == nil {
                    Divider().overlay(t.border)
                    Toggle(isOn: Binding(
                        get: { autoEnabled },
                        set: { checked in
                            var next = app.config.entities.tariffClimate
                            if advice.isPeakShift {
                                next.autoPeakShift = checked
                            } else {
                                next.autoPrecondition = checked
                            }
                            app.updateTariffClimateConfig(next)
                        }
                    )) {
                        HStack(spacing: 6) {
                            Image(systemName: "brain.head.profile")
                                .font(.system(size: 13))
                                .foregroundStyle(t.inkMuted)
                            Text(autoLabel)
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    .tint(accent)
                    HStack {
                        Spacer()
                        WcChip("Rules & Thresholds", symbol: "slider.horizontal.3") {
                            showRulesSheet = true
                        }
                    }
                }
            }
        }
        .sheet(isPresented: $showRulesSheet) {
            TariffClimateEditorSheet()
                .environment(app)
                .environment(\.wcTokens, t)
        }
    }
}

// MARK: - Mould & Condensation Watch Cards

struct MouldRiskStripCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let risks: [ClimateIntelligence.RoomMouldRisk]

    var body: some View {
        let highCount = risks.filter { $0.severity == .high }.count
        let headerTint = highCount > 0 ? t.alert : t.amber
        let badge = highCount > 0 ? "\(highCount) HIGH RISK" : "\(risks.count) WATCH"

        WcCard(padding: 16, cornerRadius: 20) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(headerTint.opacity(t.isDark ? 0.18 : 0.12))
                            .frame(width: 34, height: 34)
                        Image(systemName: "humidity.fill")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(headerTint)
                    }
                    VStack(alignment: .leading, spacing: 1) {
                        Text(app.unitPrefs.isUsEnglish ? "MOLD & CONDENSATION WATCH" : "MOULD & CONDENSATION WATCH")
                            .font(WcFont.micro)
                            .tracking(0.9)
                            .foregroundStyle(headerTint)
                        Text("\(risks.count) indoor \(risks.count == 1 ? "room" : "rooms") with elevated moisture")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(1)
                    }
                    Spacer()
                    StatusBadge(text: badge, color: headerTint)
                }

                VStack(spacing: 8) {
                    ForEach(risks.prefix(4)) { risk in
                        let rowAccent = risk.severity == .high ? t.alert : t.amber
                        let preferDry = risk.exhaustEntityId == nil || risk.exhaustIsOn
                        HStack(spacing: 10) {
                            Circle()
                                .fill(rowAccent)
                                .frame(width: 8, height: 8)
                            Button {
                                Haptics.selection()
                                app.focusedAreaId = risk.areaId
                                app.activeTab = .areas
                            } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("\(risk.areaName) · \(Int(risk.humidityPct.rounded()))% RH")
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                        .lineLimit(1)
                                    let sourceSuffix = risk.humiditySourceName.isEmpty ? "" : " · \(risk.humiditySourceName)"
                                    let dpStr = HouseUnits.formatCanonicalTempC(risk.dewPointC, prefs: app.unitPrefs, decimals: 1, includeUnit: false)
                                    let rmStr = HouseUnits.formatCanonicalTempC(risk.tempC, prefs: app.unitPrefs, decimals: 1, includeUnit: false)
                                    Text("Dew \(dpStr) · \(rmStr) room\(sourceSuffix)")
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.inkMuted)
                                        .lineLimit(1)
                                    Text(risk.guidanceText)
                                        .font(WcFont.micro)
                                        .foregroundStyle(rowAccent)
                                        .lineLimit(2)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                            }
                            .buttonStyle(.plain)

                            if risk.alreadyMitigating {
                                Text(risk.exhaustIsOn ? "Exhaust On" : "Drying")
                                    .font(WcFont.micro)
                                    .foregroundStyle(Color(hex: 0x14B8A6))
                                    .lineLimit(1)
                                    .fixedSize(horizontal: true, vertical: false)
                            } else if let actionLabel = risk.primaryActionLabel {
                                let btnTint = preferDry ? Color(hex: 0x14B8A6) : rowAccent
                                Button(actionLabel) {
                                    app.mitigateMouldRisk(risk, preferDry: preferDry)
                                }
                                .font(WcFont.micro)
                                .foregroundStyle(btnTint)
                                .lineLimit(1)
                                .fixedSize(horizontal: true, vertical: false)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(Capsule().fill(btnTint.opacity(t.isDark ? 0.20 : 0.14)))
                                .overlay(Capsule().strokeBorder(btnTint.opacity(0.42), lineWidth: 1))
                                .buttonStyle(.plain)
                            }
                            Button {
                                app.dismissMouldRisk(risk.areaId)
                            } label: {
                                Image(systemName: "xmark")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(t.inkMuted)
                                    .frame(width: 24, height: 24)
                                    .background(Circle().fill(t.surface))
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Dismiss \(risk.areaName) mould alert")
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 9)
                        .background(RoundedRectangle(cornerRadius: 13, style: .continuous).fill(t.sunken))
                        .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                    }
                }
            }
        }
    }
}

struct RoomMouldRiskCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let risk: ClimateIntelligence.RoomMouldRisk

    var body: some View {
        let isHigh = risk.severity == .high
        let accent = isHigh ? t.alert : t.amber

        WcCard(padding: 16, cornerRadius: 20, activeTint: accent) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .top, spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(accent.opacity(t.isDark ? 0.18 : 0.12))
                            .frame(width: 38, height: 38)
                        Image(systemName: "humidity.fill")
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(accent)
                    }
                    VStack(alignment: .leading, spacing: 3) {
                        let riskWord = app.unitPrefs.isUsEnglish ? "MOLD" : "MOULD"
                        let dpStr = HouseUnits.formatCanonicalTempC(risk.dewPointC, prefs: app.unitPrefs, decimals: 1, includeUnit: false)
                        let rmStr = HouseUnits.formatCanonicalTempC(risk.tempC, prefs: app.unitPrefs, decimals: 1, includeUnit: false)
                        Text(isHigh ? "\(riskWord) & CONDENSATION RISK · HIGH" : "HUMIDITY WATCH")
                            .font(WcFont.micro)
                            .tracking(0.8)
                            .foregroundStyle(accent)
                            .lineLimit(1)
                        Text("\(Int(risk.humidityPct.rounded()))% RH · Dew \(dpStr) (\(rmStr))")
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                            .lineLimit(2)
                        let sources = [
                            risk.humiditySourceName.isEmpty ? nil : "Humidity: \(risk.humiditySourceName)",
                            (risk.tempSourceName.isEmpty || risk.tempSourceName == risk.humiditySourceName) ? nil : "Temp: \(risk.tempSourceName)"
                        ].compactMap { $0 }
                        if !sources.isEmpty {
                            Text("Sensor: \(sources.joined(separator: " · "))")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.ink)
                                .lineLimit(2)
                        }
                        Text(risk.reason)
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(2)
                        Text(risk.guidanceText)
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(accent)
                            .lineLimit(2)
                    }
                    Spacer(minLength: 4)
                    if risk.alreadyMitigating {
                        StatusBadge(text: risk.exhaustIsOn ? "Exhaust On" : "Drying", color: Color(hex: 0x14B8A6))
                    }
                    Button {
                        app.dismissMouldRisk(risk.areaId)
                    } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(t.inkMuted)
                            .frame(width: 26, height: 26)
                            .background(Circle().fill(t.sunken))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Dismiss mould alert")
                }
                if !risk.alreadyMitigating && ((risk.exhaustEntityId != nil && !risk.exhaustIsOn) || risk.dryClimateId != nil) {
                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        if risk.exhaustEntityId != nil && !risk.exhaustIsOn {
                            Button("Exhaust On") {
                                app.mitigateMouldRisk(risk, preferDry: false)
                            }
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(.white)
                            .lineLimit(1)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(Capsule().fill(accent))
                            .buttonStyle(.plain)
                        }
                        if risk.dryClimateId != nil {
                            let primary = risk.exhaustEntityId == nil || risk.exhaustIsOn
                            Button("Dry 1h") {
                                app.mitigateMouldRisk(risk, preferDry: true)
                            }
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(primary ? .white : Color(hex: 0x14B8A6))
                            .lineLimit(1)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(Capsule().fill(primary ? Color(hex: 0x14B8A6) : t.sunken))
                            .overlay(Capsule().strokeBorder(primary ? .clear : Color(hex: 0x14B8A6).opacity(0.45), lineWidth: 1))
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
    }
}

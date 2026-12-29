import SwiftUI
import Charts
import HouseCore

/// Live Solar, Battery, Grid, Tariff, Power Breakdown, Swift Charts 24h Curve, and EV tab
/// matching Android `Energy.kt` + `EnergyExtras.kt`.
struct EnergyTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    private var colSolar: Color { t.solar }
    private var colBattery: Color { t.battery }
    private var colBatOut: Color { t.isDark ? Color(hex: 0x2BC4B2) : Color(hex: 0x0E8E80) }
    private var colBatIn: Color { t.ev }
    private var colHouse: Color { t.house }
    private var colGrid: Color { t.cool }
    private var colExport: Color { t.export }
    private var colCar: Color { t.ev }

    private struct ChartPoint: Identifiable {
        let id: String
        let date: Date
        let series: String
        let kw: Double
    }

    @State private var chartPoints: [ChartPoint] = []
    @State private var hourlySlices: [HourlyEnergySlice] = []
    @State private var loadingChart = false
    @State private var expandedConsumerKeys: Set<String> = []
    @State private var showTariffSheet = false
    @State private var autopilotApplied = false
    @State private var monthlySavings: Double = {
        let defaults = UserDefaults.standard
        let current = defaults.double(forKey: "energy_monthly_savings")
        if current != 0 { return current }
        let legacy = defaults.double(forKey: "energy_monthly_savings_aud")
        if legacy != 0 { defaults.set(legacy, forKey: "energy_monthly_savings") }
        return legacy
    }()
    @State private var dismissVersion = 0

    private func isDismissed(_ key: String) -> Bool {
        _ = dismissVersion
        return UserDefaults.standard.double(forKey: key) > Date().timeIntervalSince1970
    }

    private func dismissFor24h(_ key: String) {
        UserDefaults.standard.set(Date().timeIntervalSince1970 + 86_400, forKey: key)
        dismissVersion &+= 1
    }

    private var thermalAdvice: ThermalAdvice? {
        ThermalAdvice.evaluate(config: app.config, entities: app.visibleEntities)
    }

    var body: some View {
        let snap = EnergySnapshot.from(config: app.config, entities: app.visibleEntities)
        let totalW = snap.loadKw.map { max(0.0, $0 * 1000.0) }
        let breakdown = PowerBreakdown.compute(config: app.config, entities: app.visibleEntities, totalHouseWatts: totalW)
        let plugCosts = app.runningPlugCosts
        let subSplits = app.subMeterSplits

        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                let autopilotPlan = EnergyAutopilotEngine.buildNightPlan(config: app.config, entities: app.visibleEntities)
                let visibleAnomalies = isDismissed("energy_watchdog_dismissed_until")
                    ? []
                    : ApplianceAnomalyEngine.detect(config: app.config, entities: app.visibleEntities)
                        .filter { !isDismissed("energy_anom_dismissed_\($0.entityId)") }
                let showAutopilot = !isDismissed("energy_autopilot_dismissed_until") && (!autopilotPlan.slots.isEmpty || monthlySavings > 0.01)
                if !snap.hasAnyData && breakdown.consumers.isEmpty && plugCosts.isEmpty && subSplits.isEmpty {
                    let detected = EntityAutoDetector.detect(current: app.config.entities, entities: app.visibleEntities)
                    EmptyStateCard(
                        symbol: "bolt.slash",
                        title: detected.filledCount > 0 ? "\(detected.filledCount) Energy Sensors Found" : "No Energy Sensors Mapped",
                        message: detected.filledCount > 0
                            ? "Tap Auto-Detect to link your solar, battery, grid, or EV sensors automatically."
                            : "Open Settings → Rooms & Sync → Configure Entities to map solar, battery, grid, or EV sensors visually.",
                        actionTitle: (app.haState.isAdmin && detected.filledCount > 0) ? "Auto-Detect & Link" : "Open Settings",
                        action: {
                            if app.haState.isAdmin && detected.filledCount > 0 {
                                _ = app.runAutoDetect()
                            } else {
                                app.showSettings = true
                            }
                        }
                    )
                } else {
                    let hasLiveFlow = snap.solarKw != nil || snap.loadKw != nil || snap.batteryKw != nil || snap.soc != nil || snap.importKw != nil || snap.exportKw != nil
                    if hasLiveFlow {
                        livePowerHero(snap)
                    }
                    if showAutopilot {
                        WcCard(padding: 16, activeTint: t.accent2) {
                            VStack(alignment: .leading, spacing: 10) {
                                HStack(alignment: .top, spacing: 8) {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("24H AUTOPILOT & SAVINGS")
                                            .font(WcFont.micro)
                                            .foregroundStyle(t.accent2)
                                        Text(autopilotPlan.headline)
                                            .font(WcFont.bodySmSemi)
                                            .foregroundStyle(t.ink)
                                    }
                                    Spacer()
                                    if monthlySavings > 0.01 {
                                        StatusBadge(
                                            text: String(format: "%@%.2f/mo saved", autopilotPlan.currencySymbol, monthlySavings),
                                            color: t.accent2
                                        )
                                    }
                                    Button {
                                        dismissFor24h("energy_autopilot_dismissed_until")
                                    } label: {
                                        Image(systemName: "xmark")
                                            .font(.system(size: 11, weight: .semibold))
                                            .foregroundStyle(t.inkMuted)
                                            .frame(width: 26, height: 26)
                                            .background(Circle().fill(t.sunken))
                                    }
                                    .buttonStyle(.plain)
                                    .accessibilityLabel("Dismiss 24h autopilot")
                                }
                                ForEach(autopilotPlan.slots) { slot in
                                    HStack(spacing: 10) {
                                        StatusBadge(text: slot.actionBadge, color: t.accent2)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(slot.title).font(WcFont.bodySmSemi).foregroundStyle(t.ink).lineLimit(2)
                                            Text("\(slot.windowLabel) · \(slot.detail)").font(WcFont.micro).foregroundStyle(t.inkMuted).lineLimit(2)
                                        }
                                        Spacer()
                                        if slot.estSavings > 0.01 {
                                            Text(String(format: "+%@%.2f", autopilotPlan.currencySymbol, slot.estSavings))
                                                .font(WcFont.bodySmSemi)
                                                .foregroundStyle(t.accent2)
                                        }
                                    }
                                    .padding(9)
                                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                }
                                if !app.isRestrictedSession && !autopilotPlan.applyCalls.isEmpty {
                                    Button {
                                        Haptics.medium()
                                        Task { await app.ha.executeServiceCalls(autopilotPlan.applyCalls) }
                                        let next = monthlySavings + autopilotPlan.projectedSessionSavings
                                        monthlySavings = next
                                        UserDefaults.standard.set(next, forKey: "energy_monthly_savings")
                                        autopilotApplied = true
                                    } label: {
                                        Text(autopilotApplied ? "Tonight's Optimization Applied ✓" : "Let House Optimize Tonight")
                                            .font(WcFont.bodySmSemi)
                                            .foregroundStyle(autopilotApplied ? t.accent2 : .white)
                                            .frame(maxWidth: .infinity)
                                            .padding(.vertical, 10)
                                            .background(Capsule().fill(autopilotApplied ? t.accent2.opacity(0.16) : t.accent2))
                                    }
                                    .buttonStyle(.plain)
                                    .disabled(autopilotApplied)
                                }
                            }
                        }
                    }
                    if !visibleAnomalies.isEmpty {
                        WcCard(padding: 14, activeTint: t.amber) {
                            VStack(alignment: .leading, spacing: 8) {
                                HStack {
                                    Text("SILENT APPLIANCE & HVAC WATCHDOG")
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.amber)
                                    Spacer()
                                    Button {
                                        dismissFor24h("energy_watchdog_dismissed_until")
                                    } label: {
                                        Image(systemName: "xmark")
                                            .font(.system(size: 11, weight: .semibold))
                                            .foregroundStyle(t.inkMuted)
                                            .frame(width: 24, height: 24)
                                            .background(Circle().fill(t.sunken))
                                    }
                                    .buttonStyle(.plain)
                                    .accessibilityLabel("Dismiss watchdog")
                                }
                                ForEach(visibleAnomalies) { a in
                                    HStack(alignment: .center, spacing: 8) {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(a.title).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                            Text(a.detail).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                        }
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                        Button {
                                            dismissFor24h("energy_anom_dismissed_\(a.entityId)")
                                        } label: {
                                            Image(systemName: "xmark")
                                                .font(.system(size: 10, weight: .semibold))
                                                .foregroundStyle(t.inkMuted)
                                                .frame(width: 22, height: 22)
                                                .background(Circle().fill(t.surface))
                                        }
                                        .buttonStyle(.plain)
                                        .accessibilityLabel("Dismiss \(a.title)")
                                    }
                                    .padding(9)
                                    .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(t.sunken))
                                }
                            }
                        }
                    }
                    if hasLiveFlow || snap.dailyImport != nil || snap.dailyExport != nil || snap.dailySolar != nil {
                        tariffAdviceCard(snap)
                    }
                    if let advice = thermalAdvice {
                        thermalAdviceCard(advice)
                    }
                    if !chartPoints.isEmpty || loadingChart {
                        powerHistoryChartCard
                    }
                    if !breakdown.consumers.isEmpty {
                        powerBreakdownCard(breakdown)
                    }
                    if !plugCosts.isEmpty {
                        RunningPlugCostsCard(costs: plugCosts)
                    }
                    if !subSplits.isEmpty {
                        SubMeterSplitCard(splits: subSplits)
                    }
                    if snap.dailySolar != nil || snap.dailyLoad != nil || snap.dailyImport != nil || snap.forecastToday != nil {
                        dailyTotalsAndForecastCard(snap)
                    }
                    EnergyParitySectionView(snap: snap)
                    if !snap.vehicles.isEmpty {
                        vehiclesSection(snap)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 90)
        }
        .task(id: "\(app.haState.link)_\(app.haState.homeTimeZoneId)") {
            if app.haState.link == .online {
                await load24hStatistics()
            }
        }
        .sheet(isPresented: $showTariffSheet) {
            TariffConfigEditorSheet()
                .environment(app)
                .environment(\.wcTokens, t)
        }
    }

    // MARK: - Live Energy Flow Hero

    private func livePowerHero(_ snap: EnergySnapshot) -> some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 14) {
                WcSectionHeader("Live Power Flow") {
                    if let soc = snap.soc {
                        StatusBadge(text: "BAT \(Int(soc.rounded()))%", color: colBattery)
                    }
                }

                LazyVGrid(columns: [GridItem(.adaptive(minimum: 140, maximum: 260), spacing: 10)], spacing: 10) {
                    if let solar = snap.solarKw {
                        flowNode(
                            title: "Solar",
                            value: EnergySnapshot.formatPowerKw(max(0, solar)),
                            subtitle: pvStringsSubtitle(snap),
                            symbol: "sun.max.fill",
                            tint: colSolar
                        )
                    }
                    if let load = snap.loadKw {
                        flowNode(
                            title: "House",
                            value: EnergySnapshot.formatPowerKw(max(0, load)),
                            subtitle: "Current draw",
                            symbol: "house.fill",
                            tint: colHouse
                        )
                    }
                    if snap.batteryKw != nil || snap.soc != nil {
                        let bk = snap.batteryKw ?? 0.0
                        let charging = bk > 0.05
                        let discharging = bk < -0.05
                        let sub = charging ? "Charging" : (discharging ? "Supplying home" : "Standby")
                        let tint = charging ? colBatIn : (discharging ? colBatOut : colBattery)
                        flowNode(
                            title: "Battery",
                            value: snap.batteryKw.map { EnergySnapshot.formatPowerKw(abs($0)) } ?? "\(Int((snap.soc ?? 0).rounded()))%",
                            subtitle: snap.soc.map { "\(sub) · \(Int($0.rounded()))%" } ?? sub,
                            symbol: charging ? "battery.100percent.bolt" : "battery.75percent",
                            tint: tint
                        )
                    }
                    if snap.importKw != nil || snap.exportKw != nil {
                        let imp = max(0, snap.importKw ?? 0)
                        let exp = max(0, snap.exportKw ?? 0)
                        let exporting = exp > imp && exp > 0.02
                        flowNode(
                            title: exporting ? "Grid Export" : "Grid Import",
                            value: EnergySnapshot.formatPowerKw(exporting ? exp : imp),
                            subtitle: exporting ? "Feeding grid" : (imp > 0.02 ? "Drawing from grid" : "Balanced"),
                            symbol: "bolt.horizontal.circle.fill",
                            tint: exporting ? colExport : colGrid
                        )
                    }
                }

                if let soc = snap.soc {
                    VStack(alignment: .leading, spacing: 5) {
                        HStack {
                            Text("BATTERY CHARGE")
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkDim)
                            Spacer()
                            if let temp = snap.cellTemp {
                                Text("\(String(format: "%.1f°", temp)) · ")
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkDim)
                            }
                            Text("\(Int(soc.rounded()))%")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(colBattery)
                        }
                        GeometryReader { geo in
                            ZStack(alignment: .leading) {
                                Capsule().fill(t.sunken)
                                Capsule()
                                    .fill(
                                        LinearGradient(
                                            colors: [colBattery, colBatOut],
                                            startPoint: .leading,
                                            endPoint: .trailing
                                        )
                                    )
                                    .frame(width: max(6, geo.size.width * min(max(soc / 100.0, 0), 1)))
                            }
                        }
                        .frame(height: 8)
                    }
                    .padding(.top, 2)
                }
            }
        }
    }

    private func pvStringsSubtitle(_ snap: EnergySnapshot) -> String {
        if let s1 = snap.pv1Kw, let s2 = snap.pv2Kw {
            return "PV1 \(EnergySnapshot.formatPowerKw(s1)) · PV2 \(EnergySnapshot.formatPowerKw(s2))"
        }
        return "Generating"
    }

    private func flowNode(title: String, value: String, subtitle: String, symbol: String, tint: Color) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 6) {
                Image(systemName: symbol)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(tint)
                Text(title.uppercased())
                    .font(WcFont.micro)
                    .tracking(0.6)
                    .foregroundStyle(t.inkMuted)
                    .lineLimit(1)
            }
            Text(value)
                .font(WcFont.headlineSm)
                .monospacedDigit()
                .foregroundStyle(t.ink)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Text(subtitle)
                .font(WcFont.micro)
                .foregroundStyle(t.inkDim)
                .lineLimit(1)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(t.sunken))
        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(tint.opacity(0.24), lineWidth: 1))
    }

    // MARK: - Tariff & Cost Summary

    private func tariffAdviceCard(_ snap: EnergySnapshot) -> some View {
        let tariff = app.config.entities.tariff
        let hour = app.homeCalendar.component(.hour, from: Date())
        let period = TariffCalculator.currentPeriod(tariff, hourOfDay: hour)
        let (adviceText, goodTime) = TariffCalculator.runAdvice(
            solarKw: snap.solarKw,
            loadKw: snap.loadKw,
            batterySoc: snap.soc,
            tariff: tariff,
            hourOfDay: hour
        )
        let netCost: Double? = (snap.dailyImport != nil || snap.dailyExport != nil || !hourlySlices.isEmpty)
            ? (!hourlySlices.isEmpty
                ? TariffCalculator.dailyNetCostHourly(hours: hourlySlices, tariff: tariff)
                : TariffCalculator.dailyNetCost(importKwh: snap.dailyImport ?? 0, exportKwh: snap.dailyExport ?? 0, tariff: tariff))
            : nil
        let savings: Double? = !hourlySlices.isEmpty
            ? TariffCalculator.solarSavingsHourly(hours: hourlySlices, tariff: tariff)
            : snap.dailySolar.map {
                TariffCalculator.solarSavingsToday(pvKwh: $0, exportKwh: snap.dailyExport ?? 0, tariff: tariff)
            }

        return WcCard(padding: 16, activeTint: goodTime ? t.accent2 : (period.isPeak ? t.amber : nil)) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    Image(systemName: goodTime ? "leaf.fill" : (period.isPeak ? "exclamationmark.circle.fill" : "dollarsign.circle.fill"))
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(goodTime ? t.accent2 : (period.isPeak ? t.amber : t.accent))
                    Text(adviceText)
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.ink)
                    Spacer()
                    if app.haState.isAdmin {
                        WcChip("Tariff", symbol: "slider.horizontal.3") {
                            showTariffSheet = true
                        }
                    }
                }

                if netCost != nil || savings != nil {
                    WcFlowLayout(spacing: 14, lineSpacing: 8) {
                        if let netCost {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("EST. NET TODAY")
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkDim)
                                Text(TariffCalculator.formatMoney(netCost, symbol: tariff.currencySymbol))
                                    .font(WcFont.title)
                                    .foregroundStyle(netCost <= 0 ? t.accent2 : t.ink)
                            }
                        }
                        if let savings {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("SOLAR SAVINGS")
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkDim)
                                Text(TariffCalculator.formatMoney(savings, symbol: tariff.currencySymbol))
                                    .font(WcFont.title)
                                    .foregroundStyle(colSolar)
                            }
                        }
                        StatusBadge(
                            text: "\(period.label.uppercased()) · \(TariffCalculator.formatCents(period.ratePerKwh, symbol: tariff.currencySymbol))",
                            color: period.isPeak ? t.amber : (period.isOffPeak ? t.accent2 : t.accent)
                        )
                    }
                }
            }
        }
    }

    // MARK: - Predictive Solar Thermal Pre-Conditioning

    private func thermalAdviceCard(_ advice: ThermalAdvice) -> some View {
        let tint: Color = advice.mode == "cool" ? WcTokens.skyHex : (advice.mode == "heat" ? t.amber : t.accent2)
        return WcCard(padding: 16, activeTint: tint) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Image(systemName: advice.mode == "cool" ? "snowflake" : (advice.mode == "heat" ? "flame.fill" : "checkmark.seal.fill"))
                        .foregroundStyle(tint)
                    Text(advice.title)
                        .font(WcFont.title)
                        .foregroundStyle(t.ink)
                    Spacer()
                    StatusBadge(text: advice.badge.uppercased(), color: tint)
                }
                Text(advice.detail)
                    .font(WcFont.bodySm)
                    .foregroundStyle(t.inkMuted)
                if advice.actionable && !advice.calls.isEmpty {
                    WcChip(
                        advice.mode == "cool" ? "Pre-Cool Now" : "Pre-Heat Now",
                        symbol: "play.fill",
                        active: true,
                        activeColor: tint
                    ) {
                        app.executeServiceCalls(advice.calls, undoLabel: advice.title)
                    }
                }
            }
        }
    }

    // MARK: - 24h Power History Swift Chart

    private var powerHistoryChartCard: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("24-Hour Power Curve", subtitle: "Hourly average (kW)") {
                    Button {
                        Task { await load24hStatistics() }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(t.inkMuted)
                    }
                    .buttonStyle(.plain)
                }

                if loadingChart && chartPoints.isEmpty {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                        .frame(height: 180)
                } else {
                    Chart(chartPoints) { pt in
                        AreaMark(
                            x: .value("Time", pt.date),
                            y: .value("kW", pt.kw),
                            series: .value("Series", pt.series)
                        )
                        .interpolationMethod(.catmullRom)
                        .foregroundStyle(by: .value("Series", pt.series))
                        .opacity(0.18)

                        LineMark(
                            x: .value("Time", pt.date),
                            y: .value("kW", pt.kw),
                            series: .value("Series", pt.series)
                        )
                        .interpolationMethod(.catmullRom)
                        .lineStyle(StrokeStyle(lineWidth: 2))
                        .foregroundStyle(by: .value("Series", pt.series))
                    }
                    .chartForegroundStyleScale([
                        "Solar": colSolar,
                        "House": colHouse,
                        "Grid": colGrid,
                    ])
                    .chartXAxis {
                        AxisMarks(values: .stride(by: .hour, count: 6)) { _ in
                            AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5)).foregroundStyle(t.border)
                            AxisValueLabel(format: .dateTime.hour(.defaultDigits(amPM: .abbreviated)))
                                .foregroundStyle(t.inkDim)
                        }
                    }
                    .chartYAxis {
                        AxisMarks { _ in
                            AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5)).foregroundStyle(t.border)
                            AxisValueLabel().foregroundStyle(t.inkDim)
                        }
                    }
                    .frame(height: 190)
                }
            }
        }
    }

    // MARK: - Live Power Breakdown

    private func powerBreakdownCard(_ res: PowerBreakdownResult) -> some View {
        let denom = max(res.denominatorWatts, 1.0)
        return WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader(
                    "Where Power Is Going",
                    subtitle: res.accountedPct.map { "\($0)% accounted · \(Int(res.measuredWatts.rounded())) W measured" }
                )

                ForEach(res.consumers) { consumer in
                    let expanded = expandedConsumerKeys.contains(consumer.key)
                    let frac = min(max(consumer.watts / denom, 0.02), 1.0)
                    VStack(alignment: .leading, spacing: 6) {
                        Button {
                            if !consumer.children.isEmpty {
                                Haptics.selection()
                                withAnimation(.spring(response: 0.25, dampingFraction: 0.86)) {
                                    if expanded { expandedConsumerKeys.remove(consumer.key) }
                                    else { expandedConsumerKeys.insert(consumer.key) }
                                }
                            }
                        } label: {
                            HStack(spacing: 10) {
                                Image(systemName: symbolForCategory(consumer.category))
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundStyle(colorForCategory(consumer.category))
                                    .frame(width: 22)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(consumer.name)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                        .lineLimit(1)
                                    if let detail = consumer.detail {
                                        Text(detail)
                                            .font(WcFont.micro)
                                            .foregroundStyle(t.inkDim)
                                            .lineLimit(1)
                                    }
                                }
                                Spacer()
                                Text(consumer.watts >= 1000 ? String(format: "%.2f kW", consumer.watts / 1000.0) : "\(Int(consumer.watts.rounded())) W")
                                    .font(WcFont.bodySmSemi)
                                    .monospacedDigit()
                                    .foregroundStyle(t.ink)
                                if !consumer.children.isEmpty {
                                    Image(systemName: expanded ? "chevron.up" : "chevron.down")
                                        .font(.system(size: 11, weight: .semibold))
                                        .foregroundStyle(t.inkDim)
                                }
                            }
                        }
                        .buttonStyle(.plain)

                        GeometryReader { geo in
                            ZStack(alignment: .leading) {
                                Capsule().fill(t.sunken)
                                Capsule()
                                    .fill(colorForCategory(consumer.category))
                                    .frame(width: max(6, geo.size.width * frac))
                            }
                        }
                        .frame(height: 5)

                        if expanded && !consumer.children.isEmpty {
                            VStack(spacing: 6) {
                                ForEach(consumer.children) { child in
                                    HStack {
                                        Text(child.name)
                                            .font(WcFont.bodySm)
                                            .foregroundStyle(t.inkMuted)
                                        Spacer()
                                        Text("\(Int(child.watts.rounded())) W")
                                            .font(WcFont.bodySm)
                                            .monospacedDigit()
                                            .foregroundStyle(t.inkDim)
                                    }
                                    .padding(.leading, 32)
                                }
                            }
                            .padding(.top, 2)
                        }
                    }
                }

                if res.untrackedWatts >= 30.0 {
                    HStack {
                        Text("Base load & untracked")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkDim)
                        Spacer()
                        Text("\(Int(res.untrackedWatts.rounded())) W")
                            .font(WcFont.bodySm)
                            .monospacedDigit()
                            .foregroundStyle(t.inkDim)
                    }
                    .padding(.top, 4)
                }
            }
        }
    }

    // MARK: - Daily Totals & Forecast.Solar

    private func dailyTotalsAndForecastCard(_ snap: EnergySnapshot) -> some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Today's Energy & Forecast")
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 125, maximum: 220), spacing: 10)], spacing: 10) {
                    if let d = snap.dailySolar { kwhTile("Solar Today", d, colSolar) }
                    if let d = snap.dailyLoad { kwhTile("House Load", d, colHouse) }
                    if let d = snap.dailyImport { kwhTile("Grid Import", d, colGrid) }
                    if let d = snap.dailyExport { kwhTile("Grid Export", d, colExport) }
                    if let d = snap.dailyCharge { kwhTile("Bat Charge", d, colBatIn) }
                    if let d = snap.dailyDischarge { kwhTile("Bat Used", d, colBatOut) }
                    if let d = snap.forecastToday { kwhTile("Solar Forecast", d, colSolar) }
                    if let d = snap.forecastRemaining { kwhTile("Remaining", d, colSolar) }
                    if let d = snap.forecastTomorrow { kwhTile("Tomorrow Est.", d, colSolar) }
                }
            }
        }
    }

    private func kwhTile(_ label: String, _ kwh: Double, _ tint: Color) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(label.uppercased())
                .font(WcFont.micro)
                .foregroundStyle(t.inkDim)
                .lineLimit(1)
            Text(String(format: "%.1f kWh", kwh))
                .font(WcFont.title)
                .monospacedDigit()
                .foregroundStyle(tint)
        }
        .padding(11)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.sunken))
    }

    // MARK: - Vehicles (EVs)

    private func vehiclesSection(_ snap: EnergySnapshot) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            WcSectionHeader("Electric Vehicles")
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 300, maximum: 520), spacing: 12)], spacing: 12) {
                ForEach(snap.vehicles) { ev in
                    evCard(ev)
                }
            }
        }
    }

    private func evCard(_ ev: EvLiveStatus) -> some View {
        let charging = (ev.kw ?? 0) > 0.2 || (ev.charging?.lowercased() == "on" || ev.charging?.lowercased() == "charging")
        let lockEntity = ev.lockEntityId.nilIfBlank.flatMap { app.visibleEntities[$0] }
        let climateEntity = ev.climateEntityId.nilIfBlank.flatMap { app.visibleEntities[$0] }

        return WcCard(padding: 18, activeTint: charging ? colCar : nil) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(colCar.opacity(0.16))
                            .frame(width: 42, height: 42)
                        Image(systemName: charging ? "bolt.car.fill" : "car.fill")
                            .font(.system(size: 19, weight: .semibold))
                            .foregroundStyle(colCar)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(ev.name)
                            .font(WcFont.title)
                            .foregroundStyle(t.ink)
                        HStack(spacing: 6) {
                            StatusBadge(
                                text: ev.atHome ? "HOME" : (ev.speedKmh.map { $0 > 2 ? "DRIVING \(HouseUnits.formatSpeedKmh($0, imperial: app.unitPrefs.isImperialDistance).uppercased())" : "AWAY" } ?? "AWAY"),
                                color: ev.atHome ? t.accent2 : t.amber
                            )
                            if charging, let kw = ev.kw, kw > 0.1 {
                                StatusBadge(text: "+\(EnergySnapshot.formatPowerKw(kw))", color: colCar)
                            }
                        }
                    }
                    Spacer()
                    if let bat = ev.battery {
                        VStack(alignment: .trailing, spacing: 1) {
                            Text("\(Int(bat.rounded()))%")
                                .font(WcFont.headlineSm)
                                .foregroundStyle(t.ink)
                            if let rng = ev.range {
                                let rngUnit = ev.rangeEntityId.flatMap { app.visibleEntities[$0]?.str("unit_of_measurement") }
                                let km = HouseUnits.distanceToKm(rng, unit: rngUnit, haDefaultIsMiles: app.unitPrefs.isImperialDistance && rngUnit == nil)
                                Text(HouseUnits.formatDistanceKm(km, imperial: app.unitPrefs.isImperialDistance))
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkDim)
                            }
                        }
                    }
                }

                if lockEntity != nil || climateEntity != nil {
                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        if let lock = lockEntity {
                            let locked = lock.state == "locked"
                            WcChip(
                                locked ? "Locked" : "Unlocked",
                                symbol: locked ? "lock.fill" : "lock.open.fill",
                                active: !locked,
                                activeColor: t.alert
                            ) {
                                app.toggleEntity(lock)
                            }
                        }
                        if let clim = climateEntity {
                            let on = clim.state != "off"
                            WcChip(
                                on ? "Cabin Climate On" : "Pre-Condition Cabin",
                                symbol: "fan.fill",
                                active: on,
                                activeColor: WcTokens.skyHex
                            ) {
                                app.toggleEntity(clim)
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Load 24h Statistics

    private func load24hStatistics() async {
        let ec = app.config.entities
        var mapping: [(id: String, series: String, isWatts: Bool)] = []
        for (id, label) in [(ec.pvPower, "Solar"), (ec.loadPower, "House"), (ec.gridImportPower, "Grid"), (ec.gridExportPower, "Export")] where !id.isBlank {
            let unit = (app.visibleEntities[id]?.str("unit_of_measurement") ?? "").lowercased()
            mapping.append((id, label, unit == "w"))
        }
        guard !mapping.isEmpty else { return }
        loadingChart = true
        defer { loadingChart = false }

        let now = Date()
        let cal = app.homeCalendar
        let todayStart = cal.startOfDay(for: now)
        let tomorrowStart = cal.date(byAdding: .day, value: 1, to: todayStart) ?? todayStart.addingTimeInterval(86_400)
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        let startMs = min(nowMs - 24 * 3_600_000, Int64(todayStart.timeIntervalSince1970 * 1000))
        let endMs = max(nowMs, Int64(tomorrowStart.timeIntervalSince1970 * 1000))
        guard let stats = try? await app.ha.statistics(ids: mapping.map(\.id), startMs: startMs, endMs: endMs, period: "hour") else {
            return
        }
        var pts: [ChartPoint] = []
        var gridInByHour: [Int: Double] = [:]
        var gridOutByHour: [Int: Double] = [:]
        var solarByHour: [Int: Double] = [:]
        for entry in mapping {
            let rows = stats[entry.id] ?? []
            for (idx, row) in rows.enumerated() {
                guard let startSec = row.double("start"),
                      let mean = row.double("mean") else { continue }
                let epochSec = startSec > 10_000_000_000 ? startSec / 1000.0 : startSec
                let date = Date(timeIntervalSince1970: epochSec)
                let kw = max(0.0, entry.isWatts ? mean / 1000.0 : mean)
                if entry.series != "Export" && epochSec >= Double(nowMs - 24 * 3_600_000) / 1000.0 {
                    pts.append(ChartPoint(
                        id: "\(entry.series)_\(idx)",
                        date: date,
                        series: entry.series,
                        kw: kw
                    ))
                }
                if date >= todayStart && date < tomorrowStart {
                    let h = cal.component(.hour, from: date)
                    switch entry.series {
                    case "Grid": gridInByHour[h] = kw
                    case "Export": gridOutByHour[h] = kw
                    case "Solar": solarByHour[h] = kw
                    default: break
                    }
                }
            }
        }
        let activeHours = Set(gridInByHour.keys).union(gridOutByHour.keys).union(solarByHour.keys).sorted()
        hourlySlices = activeHours.map { h in
            HourlyEnergySlice(hour: h, gridInKwh: gridInByHour[h] ?? 0, gridOutKwh: gridOutByHour[h] ?? 0, solarKwh: solarByHour[h] ?? 0)
        }
        chartPoints = pts.sorted { $0.date < $1.date }
    }

    private func symbolForCategory(_ cat: PowerCategory) -> String {
        switch cat {
        case .ev: return "bolt.car.fill"
        case .climate: return "snowflake"
        case .pool: return "figure.pool.swim"
        case .appliance: return "washer.fill"
        case .light: return "lightbulb.fill"
        case .media: return "tv.fill"
        case .fan: return "fan.fill"
        case .plug: return "powerplug.fill"
        case .other: return "bolt.fill"
        }
    }

    private func colorForCategory(_ cat: PowerCategory) -> Color {
        switch cat {
        case .ev: return colCar
        case .climate: return t.cool
        case .pool: return colBatOut
        case .appliance: return colExport
        case .light: return colSolar
        case .media: return colHouse
        case .fan: return t.accent
        case .plug: return colExport
        case .other: return t.accent2
        }
    }
}

import SwiftUI
import HouseCore

/// SwiftUI parity section for Glance/Tuning toggle, Free Solar Scheduler, Solar Panel Health,
/// Main Fuse Guard, Reliability Scorecard, Measured Bill Impact, and Shared Utility Split.
struct EnergyParitySectionView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let snap: EnergySnapshot

    @State private var recorderSamples: [MeasuredBillImpactEngine.DailyMeterSample] = []
    @State private var arbiterEnabled = false
    @State private var fuseGuardEnabled = false
    @State private var fuseLimitW: Double = 12_000
    @State private var showExplainerTitle: String?
    @State private var showExplainerBody: String?

    private var isTuning: Bool {
        app.config.densityMode == AppConfig.densityTuning
    }

    private var gridImportW: Double? {
        guard snap.importKw != nil || snap.exportKw != nil else { return nil }
        return ((snap.importKw ?? 0.0) - (snap.exportKw ?? 0.0)) * 1000.0
    }

    private var batteryRefused: Bool {
        let state = EnergyArbiterAndReliability.evaluateBatteryPlausibility(
            batteryW: (snap.batteryKw ?? 0.0) * 1000.0,
            gridW: gridImportW ?? 0.0,
            solarW: snap.solarKw.map { $0 * 1000.0 },
            maxLoadW: (snap.loadKw ?? 0.0) * 1000.0,
            unchangedMs: nil,
            nowMs: Int64(Date().timeIntervalSince1970 * 1000),
            oldestReportMs: Int64(Date().timeIntervalSince1970 * 1000),
            changedAtMs: Int64(Date().timeIntervalSince1970 * 1000)
        )
        return state.refused
    }

    var body: some View {
        let pvHealth = EnergyArbiterAndReliability.evaluatePvHealth(dailyRatios: [])
        let hasSolar = snap.solarKw != nil || snap.dailySolar != nil || snap.batteryKw != nil
        let showSolarCards = hasSolar || arbiterEnabled || isTuning
        let showFuseCard = gridImportW != nil || fuseGuardEnabled || isTuning

        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("ENERGY CONTROLS")
                    .font(WcFont.label)
                    .tracking(1.2)
                    .foregroundStyle(t.inkMuted)
                Spacer()
                HStack(spacing: 4) {
                    WcChip("Glance", active: !isTuning) {
                        app.configStore.update { $0.densityMode = AppConfig.densityGlance }
                        app.config = app.configStore.current
                    }
                    WcChip("Tuning", active: isTuning) {
                        app.configStore.update { $0.densityMode = AppConfig.densityTuning }
                        app.config = app.configStore.current
                    }
                }
            }

            if showSolarCards {
                WcCard(padding: 16, activeTint: batteryRefused ? t.alert : nil) {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(alignment: .center, spacing: 8) {
                            Image(systemName: "sun.max.trianglebadge.exclamationmark.fill")
                                .foregroundStyle(t.solar)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Free Solar Scheduler")
                                    .font(WcFont.title)
                                    .foregroundStyle(t.ink)
                                Text(arbiterEnabled ? "Sharing spare rooftop solar in priority order" : "Runs appliances automatically when you have spare solar")
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(batteryRefused ? t.alert : t.inkMuted)
                            }
                            Spacer()
                            explainerButton("Free Solar Scheduler", "Turns on listed appliances only when extra rooftop solar would otherwise export to the grid.")
                            if app.haState.isAdmin {
                                Toggle("", isOn: $arbiterEnabled)
                                    .labelsHidden()
                                    .tint(t.accent2)
                            }
                        }
                        if batteryRefused {
                            StatusBadge(text: "Battery reading contradicted meters — check inverter app", color: t.alert)
                        }
                        if isTuning {
                            HStack(spacing: 8) {
                                Image(systemName: "battery.100percent.bolt")
                                    .foregroundStyle(t.accent)
                                Text("Home Battery (priority divider) — above shares charging solar, below uses export only.")
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkMuted)
                            }
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                        }
                    }
                }

                WcCard(padding: 16) {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Image(systemName: "waveform.path.ecg")
                                .foregroundStyle(pvHealth.alertActive ? t.alert : t.accent2)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Solar Panel Health")
                                    .font(WcFont.title)
                                    .foregroundStyle(t.ink)
                                Text(pvHealth.summary)
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(pvHealth.alertActive ? t.alert : t.inkMuted)
                            }
                            Spacer()
                            explainerButton("Solar Panel Health", "Checks sunny midday output against your trailing 80th percentile clear-sky baseline.")
                        }
                        if isTuning {
                            Text("Clear-sky ratio monitoring collects at least 30 qualifying days before raising alerts.")
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkDim)
                        }
                    }
                }
            }

            if showFuseCard {
                let frac = gridImportW.map { min(max($0 / fuseLimitW, 0), 1) } ?? 0
                let barColor: Color = frac >= 0.90 ? t.alert : (frac >= 0.78 ? t.amber : t.accent2)
                WcCard(padding: 16) {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Image(systemName: "bolt.shield.fill")
                                .foregroundStyle(barColor)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Main Fuse Guard")
                                    .font(WcFont.title)
                                    .foregroundStyle(t.ink)
                                Text(gridImportW.map { "\(Int($0.rounded())) W / \(Int(fuseLimitW.rounded())) W limit" } ?? "Pauses non-essential loads before tripping your main breaker")
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.inkMuted)
                            }
                            Spacer()
                            explainerButton("Main Fuse Guard", "Temporarily pauses low-priority appliances when total power approaches your main breaker limit.")
                            if app.haState.isAdmin {
                                Toggle("", isOn: $fuseGuardEnabled)
                                    .labelsHidden()
                                    .tint(t.accent)
                            }
                        }
                        GeometryReader { geo in
                            ZStack(alignment: .leading) {
                                Capsule().fill(t.sunken)
                                Capsule().fill(barColor).frame(width: max(4, geo.size.width * frac))
                            }
                        }
                        .frame(height: 8)
                    }
                }
            }

            if isTuning {
                let scorecard = ReliabilityScorecardEngine.evaluate(
                    app.recentReceipts.map {
                        ReliabilityScorecardEngine.ReceiptSample(
                            confirmed: $0.status == .confirmed,
                            failed: $0.status == .failed
                        )
                    }
                )
                let sym = app.config.entities.tariff.currencySymbol
                let billReport = MeasuredBillImpactEngine.evaluate(recorderSamples, currencySymbol: sym)
                let residents = EntityResolver.people(entities: app.haState.entities)
                    .map { $0.name.split(separator: " ").first.map(String.init) ?? $0.name }
                let dailyNet = (snap.dailyImport != nil || snap.dailyExport != nil)
                    ? TariffCalculator.dailyNetCost(importKwh: snap.dailyImport ?? 0, exportKwh: snap.dailyExport ?? 0, tariff: app.config.entities.tariff)
                    : nil
                let monthlyEst = dailyNet.flatMap { $0 > 0 ? $0 * 30.0 : nil }
                let splits = monthlyEst.map { UtilitySplitEngine.computeMonthlySplit(totalEnergyCost: $0, residentNames: residents) } ?? []

                WcCard(padding: 16) {
                    VStack(alignment: .leading, spacing: 6) {
                        WcSectionHeader("Reliability & Measured Proof")
                        Text("Command reliability: \(scorecard.badgeText)")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.ink)
                        Text("Bill impact: \(billReport.headline)")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                        if !splits.isEmpty {
                            Divider().overlay(t.border)
                            Text("SHARED UTILITY SPLIT")
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkDim)
                            ForEach(splits, id: \.name) { share in
                                Text("\(share.name): \(sym)\(String(format: "%.2f", share.totalOwed)) (\(sym)\(String(format: "%.2f", share.sharedPortion)) shared)")
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.ink)
                            }
                        }
                    }
                }
            }
        }
        .task(id: "\(isTuning)_\(app.haState.link.rawValue)") {
            guard isTuning, app.haState.link == .online else { return }
            await load14DayBillSamples()
        }
        .alert(showExplainerTitle ?? "", isPresented: Binding(
            get: { showExplainerTitle != nil },
            set: { if !$0 { showExplainerTitle = nil; showExplainerBody = nil } }
        )) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(showExplainerBody ?? "")
        }
    }

    private func explainerButton(_ title: String, _ message: String) -> some View {
        Button {
            Haptics.light()
            showExplainerTitle = title
            showExplainerBody = message
        } label: {
            Image(systemName: "questionmark.circle")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(t.inkMuted)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Explain \(title)")
    }

    private func load14DayBillSamples() async {
        let ec = app.config.entities
        let impId = ec.dailyGridImport.isBlank ? ec.gridImportPower : ec.dailyGridImport
        let expId = ec.dailyGridExport.isBlank ? ec.gridExportPower : ec.dailyGridExport
        let solId = ec.dailyPv.isBlank ? ec.pvPower : ec.dailyPv
        let ids = Array(Set([impId, expId, solId].filter { !$0.isBlank }))
        guard !ids.isEmpty else {
            recorderSamples = []
            return
        }
        let endMs = Int64(Date().timeIntervalSince1970 * 1000)
        let startMs = endMs - 14 * 86_400_000
        guard let stats = try? await app.ha.statistics(ids: ids, startMs: startMs, endMs: endMs, period: "day", types: ["change", "state", "mean"]) else { return }
        func extract(_ id: String, isEnergy: Bool) -> [String: Double] {
            guard !id.isBlank else { return [:] }
            let unit = (app.visibleEntities[id]?.str("unit_of_measurement") ?? "").lowercased()
            var out: [String: Double] = [:]
            for row in stats[id] ?? [] {
                guard let rawStart = row.double("start") else { continue }
                let epochSec = rawStart > 10_000_000_000 ? rawStart / 1000.0 : rawStart
                let kwh: Double
                if isEnergy {
                    guard let val = row.double("change") ?? row.double("state") else { continue }
                    kwh = unit == "wh" ? val / 1000.0 : val
                } else {
                    guard let mean = row.double("mean") else { continue }
                    let kw = unit == "w" ? mean / 1000.0 : mean
                    kwh = kw * 24.0
                }
                if kwh.isFinite && kwh >= 0 {
                    let day = AppState.isoDayFormatter.string(from: Date(timeIntervalSince1970: epochSec))
                    out[day] = kwh
                }
            }
            return out
        }
        let tf = ec.tariff
        let peak = tf.useTou ? tf.peakRate : tf.flatRate
        let off = tf.useTou ? tf.offPeakRate : tf.flatRate
        recorderSamples = MeasuredBillImpactEngine.buildDailySamplesFromRecorder(
            importByDayKwh: extract(impId, isEnergy: !ec.dailyGridImport.isBlank && impId == ec.dailyGridImport),
            exportByDayKwh: extract(expId, isEnergy: !ec.dailyGridExport.isBlank && expId == ec.dailyGridExport),
            solarByDayKwh: extract(solId, isEnergy: !ec.dailyPv.isBlank && solId == ec.dailyPv),
            peakRate: peak,
            offPeakRate: off,
            exportRate: tf.feedInRate,
            dailySupply: tf.dailySupply
        )
    }
}

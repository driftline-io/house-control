import SwiftUI
import Charts
import WebKit
import HouseCore

/// Weather tab matching Android `Weather.kt` with current hero, next-12h Rain Brief & Rain Alert,
/// Swift Charts hourly forecast, 7-day temperature range bars, UV/AQI/Wind/Dew Point Bento tiles,
/// and live animated RainViewer radar map.
struct WeatherTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    @State private var hourly: [ForecastHour] = []
    @State private var daily: [ForecastDay] = []
    @State private var loadingForecast = false

    private var weatherEntity: Entity? {
        app.currentWeather
    }

    private var uvValue: Double? {
        app.config.entities.uvEntity.nilIfBlank
            .flatMap { app.haState.entities[$0] }
            .flatMap { Double($0.state) }
            ?? weatherEntity?.double("uv_index")
    }

    private var aqiValue: Double? {
        app.config.entities.aqiEntity.nilIfBlank
            .flatMap { app.haState.entities[$0] }
            .flatMap { Double($0.state) }
    }

    private var pm25Value: Double? {
        app.config.entities.pm25Entity.nilIfBlank
            .flatMap { app.haState.entities[$0] }
            .flatMap { Double($0.state) }
    }

    private var isRainingNow: Bool {
        let cond = (app.currentWeatherCondition ?? "").lowercased()
        return ["rainy", "pouring", "lightning-rainy"].contains(cond)
    }

    private var rainBrief: RainBrief? {
        guard !hourly.isEmpty else { return nil }
        return WeatherMath.rainBrief(hourly: hourly, rainingNow: isRainingNow)
    }

    private var openRainCovers: [Entity] {
        app.config.entities.rainCovers
            .compactMap { app.haState.entities[$0] }
            .filter { $0.state == "open" || $0.state == "opening" }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if (weatherEntity == nil || weatherEntity?.available == false) && app.currentWeatherTemp == nil {
                    EmptyStateCard(
                        symbol: "cloud.sun",
                        title: "No Weather Entity Found",
                        message: "Add a Home Assistant weather integration (e.g. Met.no, OpenWeatherMap, or BOM) to see forecasts and radar."
                    )
                } else {
                    heroCard
                    if let brief = rainBrief {
                        rainBriefCard(brief)
                    }
                    if !hourly.isEmpty || loadingForecast {
                        hourlyForecastCard
                    }
                    if !daily.isEmpty {
                        dailyForecastCard
                        WeatherEnsembleConfidenceCardView(daily: daily)
                    }
                    atmosphericBentoGrid
                    if let (lat, lon) = EntityResolver.homeLatLon(entities: app.haState.entities) {
                        radarCard(lat: lat, lon: lon)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 90)
        }
        .task(id: weatherEntity?.id) {
            await loadForecasts()
        }
    }

    // MARK: - Current Conditions Hero

    private var heroCard: some View {
        let uPrefs = app.unitPrefs
        let weatherUnit = EntityResolver.currentWeatherTempUnit(config: app.config, entities: app.visibleEntities)
        func fmtW(_ raw: Double?, srcUnit: String? = weatherUnit, dec: Int = 0) -> String? {
            raw.map { HouseUnits.formatEntityTemp($0, entityUnit: srcUnit, prefs: uPrefs, decimals: dec, includeUnit: false) }
        }
        let temp = app.currentWeatherTemp
        let cond = app.currentWeatherCondition
        let apparent = weatherEntity?.double("apparent_temperature")
        let today = daily.first
        let tint = conditionTint(cond)

        return WcCard(padding: 20, activeTint: tint) {
            HStack(alignment: .center, spacing: 16) {
                VStack(alignment: .leading, spacing: 6) {
                    Text(fmtW(temp) ?? "—")
                        .font(WcFont.light(56))
                        .foregroundStyle(t.ink)
                    Text(cond.map { DomainHelpers.weatherLabel($0) } ?? "—")
                        .font(WcFont.headlineSm)
                        .foregroundStyle(t.ink)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                    HStack(spacing: 10) {
                        if let hi = fmtW(today?.high), let lo = fmtW(today?.low) {
                            Text("H:\(hi)  L:\(lo)")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.inkMuted)
                                .lineLimit(1)
                        }
                        if let appStr = fmtW(apparent) {
                            Text("Feels \(appStr)")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkDim)
                                .lineLimit(1)
                        }
                    }
                }
                Spacer()
                ZStack {
                    Circle()
                        .fill(tint.opacity(0.16))
                        .frame(width: 74, height: 74)
                    Image(systemName: DomainHelpers.weatherSymbol(cond))
                        .font(.system(size: 34, weight: .semibold))
                        .foregroundStyle(tint)
                }
            }
        }
    }

    // MARK: - Rain Brief & Actionable Rain Covers Alert

    private func rainBriefCard(_ brief: RainBrief) -> some View {
        let rainExpected = brief.levels.contains(where: { $0 > 0 }) || isRainingNow
        let tint = rainExpected ? t.accent : t.accent2

        return WcCard(padding: 16, activeTint: rainExpected ? tint : nil) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 10) {
                    Image(systemName: rainExpected ? "umbrella.fill" : "sun.max.fill")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(tint)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(brief.headline)
                            .font(WcFont.title)
                            .foregroundStyle(t.ink)
                        Text(brief.detail)
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }
                    Spacer()
                }

                // 12-hour rain intensity mini bars
                if !brief.levels.isEmpty {
                    HStack(alignment: .bottom, spacing: 4) {
                        ForEach(Array(brief.levels.enumerated()), id: \.offset) { idx, level in
                            VStack(spacing: 3) {
                                RoundedRectangle(cornerRadius: 4, style: .continuous)
                                    .fill(level == 0 ? t.sunken : tint.opacity(level == 3 ? 1.0 : (level == 2 ? 0.72 : 0.42)))
                                    .frame(height: level == 0 ? 6 : CGFloat(level * 10 + 6))
                                if idx % 3 == 0 {
                                    Text("+\(idx)h")
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.inkDim)
                                }
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }
                    .frame(height: 50, alignment: .bottom)
                }

                if rainExpected && !openRainCovers.isEmpty {
                    Divider().overlay(t.border)
                    HStack(spacing: 10) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(t.alert)
                        Text("\(openRainCovers.count) rain-sensitive blind(s) are open")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.ink)
                            .lineLimit(2)
                        Spacer(minLength: 4)
                        WcChip("Close Now", symbol: "blinds.horizontal.closed", active: true, activeColor: t.alert) {
                            let calls = openRainCovers.map {
                                ServiceCallSpec(domain: "cover", service: "close_cover", entityId: $0.id)
                            }
                            app.executeServiceCalls(calls, undoLabel: "Closed rain-sensitive blinds")
                        }
                        .fixedSize(horizontal: true, vertical: false)
                    }
                }
            }
        }
    }

    // MARK: - Hourly Forecast + Swift Chart

    private var hourlyForecastCard: some View {
        let slice = Array(hourly.prefix(24))
        return WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 14) {
                WcSectionHeader("Hourly Forecast", subtitle: "Next 24 hours") {
                    Button {
                        Task { await loadForecasts() }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(t.inkMuted)
                    }
                    .buttonStyle(.plain)
                }

                if loadingForecast && slice.isEmpty {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                        .frame(height: 150)
                } else {
                    if slice.contains(where: { $0.temp != nil }) {
                        Chart(slice) { h in
                            let dt = Date(timeIntervalSince1970: Double(h.timeMs) / 1000.0)
                            if let rawTemp = h.temp {
                                let temp = HouseUnits.entityTempToDisplay(rawTemp, unitPrefs: app.unitPrefs, entity: weatherEntity)
                                AreaMark(
                                    x: .value("Hour", dt),
                                    y: .value("Temp", temp)
                                )
                                .interpolationMethod(.catmullRom)
                                .foregroundStyle(
                                    LinearGradient(
                                        colors: [t.amber.opacity(0.32), t.amber.opacity(0.02)],
                                        startPoint: .top,
                                        endPoint: .bottom
                                    )
                                )

                                LineMark(
                                    x: .value("Hour", dt),
                                    y: .value("Temp", temp)
                                )
                                .interpolationMethod(.catmullRom)
                                .lineStyle(StrokeStyle(lineWidth: 2.5))
                                .foregroundStyle(t.amber)
                            }
                        }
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
                        .frame(height: 140)
                    }

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            ForEach(slice.prefix(14)) { h in
                                let dt = Date(timeIntervalSince1970: Double(h.timeMs) / 1000.0)
                                let weatherUnit = EntityResolver.currentWeatherTempUnit(config: app.config, entities: app.visibleEntities)
                                VStack(spacing: 6) {
                                    Text(dt, format: app.unitPrefs.use12HourClock ? .dateTime.hour(.defaultDigits(amPM: .abbreviated)) : .dateTime.hour(.twoDigits(amPM: .omitted)))
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.inkMuted)
                                    Image(systemName: DomainHelpers.weatherSymbol(h.condition))
                                        .font(.system(size: 16, weight: .semibold))
                                        .foregroundStyle(conditionTint(h.condition))
                                    Text(h.temp.map { HouseUnits.formatEntityTemp($0, entityUnit: weatherUnit, prefs: app.unitPrefs, decimals: 0, includeUnit: false) } ?? "—")
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                    if let chance = h.rainChance, chance >= 15 {
                                        Text("\(Int(chance.rounded()))%")
                                            .font(WcFont.micro)
                                            .foregroundStyle(WcTokens.skyHex)
                                    } else {
                                        Text(" ")
                                            .font(WcFont.micro)
                                    }
                                }
                                .frame(width: 54)
                                .padding(.vertical, 8)
                                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.sunken))
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - 7-Day Range Forecast

    private var dailyForecastCard: some View {
        let days = Array(daily.prefix(7))
        let weatherUnit = EntityResolver.currentWeatherTempUnit(config: app.config, entities: app.visibleEntities)
        let uPrefs = app.unitPrefs
        let minWeek = days.compactMap(\.low).min() ?? 0.0
        let maxWeek = max(days.compactMap(\.high).max() ?? 30.0, minWeek + 1.0)
        let span = maxWeek - minWeek

        return WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("7-Day Forecast")
                ForEach(Array(days.enumerated()), id: \.element.id) { idx, day in
                    let dt = Date(timeIntervalSince1970: Double(day.timeMs) / 1000.0)
                    HStack(spacing: 10) {
                        Text(idx == 0 ? "Today" : dt.formatted(.dateTime.weekday(.abbreviated)))
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.ink)
                            .frame(width: 52, alignment: .leading)

                        Image(systemName: DomainHelpers.weatherSymbol(day.condition))
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(conditionTint(day.condition))
                            .frame(width: 24)

                        Text(day.rainChance.map { $0 >= 15 ? "\(Int($0.rounded()))%" : "" } ?? "")
                            .font(WcFont.micro)
                            .foregroundStyle(WcTokens.skyHex)
                            .frame(width: 30, alignment: .leading)

                        Text(day.low.map { HouseUnits.formatEntityTemp($0, entityUnit: weatherUnit, prefs: uPrefs, decimals: 0, includeUnit: false) } ?? "—")
                            .font(WcFont.bodySm)
                            .monospacedDigit()
                            .foregroundStyle(t.inkMuted)
                            .frame(width: 32, alignment: .trailing)

                        GeometryReader { geo in
                            let loFrac = min(max(((day.low ?? minWeek) - minWeek) / span, 0), 1)
                            let hiFrac = min(max(((day.high ?? maxWeek) - minWeek) / span, loFrac), 1)
                            let barW = min(geo.size.width, max(8, geo.size.width * max(hiFrac - loFrac, 0.08)))
                            let offsetX = min(geo.size.width * loFrac, max(0, geo.size.width - barW))
                            ZStack(alignment: .leading) {
                                Capsule().fill(t.sunken)
                                Capsule()
                                    .fill(
                                        LinearGradient(
                                            colors: [WcTokens.skyHex, t.amber],
                                            startPoint: .leading,
                                            endPoint: .trailing
                                        )
                                    )
                                    .frame(width: barW)
                                    .offset(x: offsetX)
                            }
                        }
                        .frame(height: 6)

                        Text(day.high.map { HouseUnits.formatEntityTemp($0, entityUnit: weatherUnit, prefs: uPrefs, decimals: 0, includeUnit: false) } ?? "—")
                            .font(WcFont.bodySmSemi)
                            .monospacedDigit()
                            .foregroundStyle(t.ink)
                            .frame(width: 32, alignment: .trailing)
                    }
                    if idx < days.count - 1 {
                        Divider().overlay(t.border)
                    }
                }
            }
        }
    }

    // MARK: - Atmospheric Bento Grid

    private var atmosphericBentoGrid: some View {
        let uPrefs = app.unitPrefs
        let hum = weatherEntity?.double("humidity")
        let tempC = EntityResolver.currentWeatherTempC(config: app.config, entities: app.visibleEntities, haIsFahrenheit: uPrefs.haIsFahrenheit)
        let dewC = WeatherMath.dewPoint(tempC: tempC, humidityPct: hum)
        let windSpeed = weatherEntity?.double("wind_speed")
        let rawWindUnit = weatherEntity?.str("wind_speed_unit")
        let windKmh = windSpeed.map { HouseUnits.speedToKmh($0, unit: rawWindUnit, haDefaultIsMph: uPrefs.isImperialDistance && rawWindUnit == nil) }
        let windBearing = WeatherMath.windBearing(weatherEntity?.str("wind_bearing"))
        let pressure = weatherEntity?.double("pressure")
        let pressureUnit = weatherEntity?.str("pressure_unit")
        let sun = app.haState.entities["sun.sun"]

        return LazyVGrid(columns: [GridItem(.adaptive(minimum: 155, maximum: 260), spacing: 10)], spacing: 10) {
            if let hum {
                metricTile(
                    title: "Humidity",
                    value: "\(Int(hum.rounded()))%",
                    detail: dewC.map { "\(WeatherMath.humidityComfort(hum)) · Dew \(HouseUnits.formatCanonicalTempC($0, prefs: uPrefs, decimals: 1, includeUnit: false))" } ?? WeatherMath.humidityComfort(hum),
                    symbol: "humidity.fill",
                    tint: WcTokens.skyHex
                )
            }
            if let uv = uvValue {
                metricTile(
                    title: "UV Index",
                    value: String(format: "%.1f", uv),
                    detail: WeatherMath.uvLabel(uv),
                    symbol: "sun.max.trianglebadge.exclamationmark.fill",
                    tint: uv >= 8 ? t.alert : (uv >= 6 ? t.amber : t.accent2)
                )
            }
            if let windKmh {
                metricTile(
                    title: "Wind",
                    value: HouseUnits.formatSpeedKmh(windKmh, imperial: uPrefs.isImperialDistance),
                    detail: windBearing.map { "Bearing \(Int($0.rounded()))°" } ?? "Steady",
                    symbol: "wind",
                    tint: Color(hex: 0x14B8A6)
                )
            }
            if let pressure {
                metricTile(
                    title: "Pressure",
                    value: HouseUnits.formatPressure(pressure, unit: pressureUnit, imperial: uPrefs.isImperialDistance),
                    detail: HouseUnits.pressureToHpa(pressure, unit: pressureUnit) >= 1015 ? "High pressure" : "Low pressure",
                    symbol: "gauge.medium",
                    tint: t.accent
                )
            }
            if let aqi = aqiValue {
                metricTile(
                    title: "Air Quality",
                    value: "\(Int(aqi.rounded()))",
                    detail: pm25Value.map { "\(WeatherMath.aqiLabel(aqi)) · PM2.5 \(String(format: "%.1f", $0))" } ?? WeatherMath.aqiLabel(aqi),
                    symbol: "aqi.medium",
                    tint: aqi <= 50 ? t.accent2 : (aqi <= 100 ? t.amber : t.alert)
                )
            }
            if let sun, let rising = sun.str("next_rising"), let setting = sun.str("next_setting") {
                let isDay = sun.state == "above_horizon"
                let nextMs = WeatherMath.parseISO8601Ms(isDay ? setting : rising)
                let nextLabel = nextMs.map {
                    Date(timeIntervalSince1970: Double($0) / 1000.0).formatted(.dateTime.hour().minute())
                } ?? "—"
                metricTile(
                    title: isDay ? "Sunset" : "Sunrise",
                    value: nextLabel,
                    detail: isDay ? "Daylight" : "Night",
                    symbol: isDay ? "sunset.fill" : "sunrise.fill",
                    tint: t.amber
                )
            }
        }
    }

    private func metricTile(title: String, value: String, detail: String, symbol: String, tint: Color) -> some View {
        WcCard(padding: 15, cornerRadius: 20) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 6) {
                    Image(systemName: symbol)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(tint)
                    Text(title.uppercased())
                        .font(WcFont.micro)
                        .tracking(0.6)
                        .foregroundStyle(t.inkMuted)
                }
                Text(value)
                    .font(WcFont.headlineSm)
                    .foregroundStyle(t.ink)
                Text(detail)
                    .font(WcFont.micro)
                    .foregroundStyle(t.inkDim)
                    .lineLimit(1)
            }
        }
    }

    // MARK: - Live RainViewer Radar Card

    private func radarCard(lat: Double, lon: Double) -> some View {
        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Live Rain Radar", subtitle: "RainViewer precipitation overlay")
                RainRadarWebView(lat: lat, lon: lon, isDark: t.isDark)
                    .frame(height: 250)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(t.border, lineWidth: 1))
            }
        }
    }

    // MARK: - Data Loading & Styling

    private func loadForecasts() async {
        guard let entityId = weatherEntity?.id else { return }
        loadingForecast = true
        defer { loadingForecast = false }
        async let hTask = try? app.ha.forecast(entityId: entityId, type: "hourly")
        async let dTask = try? app.ha.forecast(entityId: entityId, type: "daily")
        let (hRaw, dRaw) = await (hTask, dTask)
        if let hRaw { hourly = WeatherMath.parseHourly(hRaw) }
        if let dRaw { daily = WeatherMath.parseDaily(dRaw) }
    }

    private func conditionTint(_ cond: String?) -> Color {
        switch (cond ?? "").lowercased() {
        case "sunny", "partlycloudy": return t.amber
        case "clear-night": return Color(hex: 0x6366F1)
        case "rainy", "pouring": return t.accent
        case "lightning", "lightning-rainy": return Color(hex: 0x8B5CF6)
        case "snowy", "snowy-rainy": return WcTokens.skyHex
        case "windy", "windy-variant": return Color(hex: 0x14B8A6)
        default: return t.inkMuted
        }
    }
}

// MARK: - RainViewer Embedded Map

private struct RainRadarWebView: UIViewRepresentable {
    let lat: Double
    let lon: Double
    let isDark: Bool

    func makeCoordinator() -> RadarNavigationGuard {
        RadarNavigationGuard()
    }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.websiteDataStore = .nonPersistent()
        let wv = WKWebView(frame: .zero, configuration: cfg)
        wv.navigationDelegate = context.coordinator
        wv.isOpaque = false
        wv.backgroundColor = .clear
        wv.scrollView.isScrollEnabled = false
        loadRadar(into: wv)
        return wv
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {
        let key = "\((lat * 100).rounded())_\((lon * 100).rounded())_\(isDark)"
        if uiView.accessibilityIdentifier != key {
            uiView.accessibilityIdentifier = key
            loadRadar(into: uiView)
        }
    }

    private func loadRadar(into wv: WKWebView) {
        let themeParam = isDark ? "2" : "1"
        // Coarsen coordinates to ~1.1 km precision before sending to third-party radar embed
        let coarseLat = (lat * 100.0).rounded() / 100.0
        let coarseLon = (lon * 100.0).rounded() / 100.0
        let urlStr = "https://www.rainviewer.com/map.html?loc=\(coarseLat),\(coarseLon),8&oFa=0&oC=0&oU=0&oCS=1&oF=0&oAP=1&c=3&o=83&lm=1&layer=radar&sm=1&sn=1&th=\(themeParam)"
        if let url = URL(string: urlStr) {
            wv.load(URLRequest(url: url))
        }
    }

    final class RadarNavigationGuard: NSObject, WKNavigationDelegate {
        private static let allowedSuffixes = [
            "rainviewer.com",
            "openstreetmap.org",
            "cartocdn.com",
        ]

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            guard let url = navigationAction.request.url else {
                decisionHandler(.cancel)
                return
            }
            let str = url.absoluteString.lowercased()
            if str == "about:blank" {
                decisionHandler(.allow)
                return
            }
            guard url.scheme?.lowercased() == "https",
                  let host = url.host?.lowercased() else {
                decisionHandler(.cancel)
                return
            }
            let allowed = Self.allowedSuffixes.contains { host == $0 || host.hasSuffix(".\($0)") }
            decisionHandler(allowed ? .allow : .cancel)
        }
    }
}

import SwiftUI
import HouseCore

/// Dedicated EV & Vehicle telemetry + control tab matching Android `Vehicles.kt`.
struct CarsTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.openURL) private var openURL

    @State private var selectedIndex: Int = 0
    @State private var confirmLockToggle = false
    @State private var confirmCableLockUnlock: Entity?
    @State private var confirmClosure: (title: String, entity: Entity, service: String)?
    @State private var confirmHonk = false
    @State private var showAddManualCar = false

    private var vehicles: [VehicleSnapshot] {
        VehicleDiscovery.discover(
            config: app.config,
            entities: app.visibleEntities,
            haDefaultIsF: app.haState.homeUnitSystem.isFahrenheit
        )
    }

    var body: some View {
        let list = vehicles
        let prefs = app.unitPrefs

        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if list.isEmpty {
                    EmptyStateCard(
                        symbol: "car.fill",
                        title: HouseStrings.localized("ev.empty.title", fallback: "No vehicles detected"),
                        message: "Add an EV integration in Home Assistant or add a manual car below.",
                        actionTitle: app.haState.isAdmin ? "Add Manual Car" : nil,
                        action: app.haState.isAdmin ? { showAddManualCar = true } : nil
                    )
                } else {
                    if list.count > 1 || app.haState.isAdmin {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(Array(list.enumerated()), id: \.element.id) { idx, v in
                                    WcChip(v.name, symbol: "car.fill", active: idx == min(selectedIndex, list.count - 1)) { selectedIndex = idx }
                                }
                                if app.haState.isAdmin {
                                    WcChip("Add Car", symbol: "plus", active: false, activeColor: t.accent) { showAddManualCar = true }
                                }
                            }
                        }
                    }

                    let v = list[min(selectedIndex, list.count - 1)]
                    heroCard(v, prefs: prefs)
                    chargingCard(v, prefs: prefs)
                    securityClosuresCard(v)
                    climateComfortCard(v, prefs: prefs)
                    if v.tireFL != nil || v.tireFR != nil || v.tireRL != nil || v.tireRR != nil { tiresCard(v) }
                    tripAndActionsCard(v, prefs: prefs)
                    VehicleGarageExtrasCard(vehicle: v, canEdit: app.haState.isAdmin) { updated in
                        var evs = app.config.entities.resolvedEvs()
                        if v.index < evs.count { evs[v.index] = updated } else { evs.append(updated) }
                        app.updateEntityConfig { $0 = $0.withEvs(evs) }
                    }
                }
            }
            .padding(16)
            .frame(maxWidth: 980)
            .frame(maxWidth: .infinity)
        }
        .confirmationDialog(
            confirmLockToggle ? "Unlock Vehicle?" : "",
            isPresented: $confirmLockToggle,
            titleVisibility: .visible
        ) {
            let v = list.isEmpty ? nil : list[min(selectedIndex, list.count - 1)]
            if let lock = v?.lockEntity {
                Button("Unlock \(v?.name ?? "Vehicle")", role: .destructive) {
                    Task { try? await app.ha.callService(domain: "lock", service: "unlock", entityId: lock.id) }
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .confirmationDialog(
            confirmClosure?.title ?? "",
            isPresented: Binding(
                get: { confirmClosure != nil },
                set: { if !$0 { confirmClosure = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let item = confirmClosure {
                Button(item.title, role: .destructive) {
                    Task { try? await app.ha.callService(domain: item.entity.domain, service: item.service, entityId: item.entity.id) }
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .confirmationDialog(
            "Sound Vehicle Horn?",
            isPresented: $confirmHonk,
            titleVisibility: .visible
        ) {
            let v = list.isEmpty ? nil : list[min(selectedIndex, list.count - 1)]
            if let honk = v?.honkButton {
                Button("Honk Horn", role: .destructive) {
                    app.pressButton(honk.id)
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .confirmationDialog(
            "Unlock Charge Cable?",
            isPresented: Binding(
                get: { confirmCableLockUnlock != nil },
                set: { if !$0 { confirmCableLockUnlock = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let cableLock = confirmCableLockUnlock {
                Button("Unlock Charge Cable", role: .destructive) {
                    Task { try? await app.ha.callService(domain: "lock", service: "unlock", entityId: cableLock.id) }
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .sheet(isPresented: $showAddManualCar) {
            AddManualVehicleSheet { ev in
                var evs = app.config.entities.resolvedEvs(); evs.append(ev)
                app.updateEntityConfig { $0 = $0.withEvs(evs) }; selectedIndex = max(0, evs.count - 1)
            }
        }
    }

    // MARK: - Hero Stage

    @ViewBuilder
    private func heroCard(_ v: VehicleSnapshot, prefs: ResolvedUnitPrefs) -> some View {
        let badge: (String, Color) = {
            switch v.motionState {
            case .driving: return ("DRIVING", t.accent)
            case .charging: return ("CHARGING", t.accent2)
            case .parkedHome: return ("AT HOME", t.accent2)
            case .parkedAway: return ("PARKED AWAY", t.amber)
            case .asleep: return ("SLEEPING", t.inkMuted)
            }
        }()
        let rangeKm = v.rangeRaw.map {
            HouseUnits.distanceToKm($0, unit: v.rangeUnit, haDefaultIsMiles: prefs.isImperialDistance)
        }
        let rangeStr = rangeKm.map { HouseUnits.formatDistanceKm($0, imperial: prefs.isImperialDistance) } ?? "—"

        WcCard(padding: 18, activeTint: v.isCharging ? t.accent2 : (v.motionState == .driving ? t.accent : nil)) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .top, spacing: 12) {
                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 8) {
                            Text(v.name)
                                .font(WcFont.title)
                                .foregroundStyle(t.ink)
                            StatusBadge(text: badge.0, color: badge.1)
                        }
                        let sub: String = {
                            var parts: [String] = []
                            if !v.subtitle.isEmpty { parts.append(v.subtitle) }
                            if let shift = v.shiftState, !shift.isEmpty { parts.append("Gear \(shift)") }
                            if let spd = v.speedKmh, spd > 1.0 {
                                parts.append(HouseUnits.formatSpeedKmh(spd, imperial: prefs.isImperialDistance))
                            }
                            if let loc = v.locationTracker?.state, !loc.isEmpty {
                                parts.append(loc.replacingOccurrences(of: "_", with: " ").capitalized)
                            }
                            return parts.joined(separator: " · ")
                        }()
                        if !sub.isEmpty {
                            Text(sub)
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    Spacer()
                    if let pct = v.batteryPct {
                        VStack(alignment: .trailing, spacing: 2) {
                            Text("\(pct)%")
                                .font(WcFont.displaySm)
                                .foregroundStyle(pct <= 15 ? t.alert : (v.isCharging ? t.accent2 : t.ink))
                            Text(rangeStr)
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                }

                if let url = v.activeImageUrl {
                    HaProxyAsyncImage(path: url)
                        .frame(maxWidth: .infinity)
                        .frame(height: 150)
                        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(t.sunken))
                        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                }

                if let pct = v.batteryPct {
                    GeometryReader { geo in
                        let frac = min(max(Double(pct) / 100.0, 0.0), 1.0)
                        ZStack(alignment: .leading) {
                            Capsule().fill(t.sunken)
                            Capsule()
                                .fill(pct <= 15 ? t.alert : (v.isCharging ? t.accent2 : t.accent))
                                .frame(width: max(8, geo.size.width * frac))
                        }
                    }
                    .frame(height: 10)
                }

                HStack(spacing: 12) {
                    if let insideC = v.insideTempC {
                        miniStat(
                            symbol: "car.side.air.circulate.fill",
                            label: "Cabin",
                            value: HouseUnits.formatCanonicalTempC(insideC, prefs: prefs, decimals: prefs.isFahrenheit ? 0 : 1)
                        )
                    }
                    if let outC = v.outsideTempC {
                        miniStat(
                            symbol: "thermometer.sun.fill",
                            label: "Outside",
                            value: HouseUnits.formatCanonicalTempC(outC, prefs: prefs, decimals: 0)
                        )
                    }
                    if let odo = v.odometerRaw {
                        let odoKm = HouseUnits.distanceToKm(odo, unit: v.odometerUnit, haDefaultIsMiles: prefs.isImperialDistance)
                        miniStat(
                            symbol: "gauge.with.dots.needle.33percent",
                            label: "Odometer",
                            value: HouseUnits.formatDistanceKm(odoKm, imperial: prefs.isImperialDistance)
                        )
                    }
                }
            }
        }
    }

    // MARK: - Charging & Battery

    @ViewBuilder
    private func chargingCard(_ v: VehicleSnapshot, prefs: ResolvedUnitPrefs) -> some View {
        let hasChargingControls = v.chargeSwitch != nil || v.chargeLimitNumber != nil || v.chargeCurrentNumber != nil || v.chargePowerKw != nil || v.cablePlugged != nil
        if hasChargingControls {
            WcCard(padding: 18) {
                VStack(alignment: .leading, spacing: 12) {
                    WcSectionHeader("Charging & Battery") {
                        if let plugged = v.cablePlugged {
                            StatusBadge(
                                text: v.isCharging ? "CHARGING" : (plugged ? "PLUGGED IN" : "UNPLUGGED"),
                                color: v.isCharging ? t.accent2 : (plugged ? t.accent : t.inkDim)
                            )
                        }
                    }

                    HStack(spacing: 10) {
                        if let kw = v.chargePowerKw {
                            miniStat(symbol: "bolt.fill", label: "Power", value: EnergySnapshot.formatPowerKw(kw))
                        }
                        if let rate = v.chargeRate {
                            let kmh = HouseUnits.speedToKmh(rate, unit: v.chargeRateUnit, haDefaultIsMph: prefs.isImperialDistance)
                            miniStat(symbol: "speedometer", label: "Rate", value: HouseUnits.formatSpeedKmh(kmh, imperial: prefs.isImperialDistance))
                        }
                        if let kwh = v.energyAddedKwh {
                            miniStat(symbol: "plus.circle.fill", label: "Added", value: String(format: "%.1f kWh", kwh))
                        }
                        if let amps = v.chargerCurrentA {
                            let vStr = v.chargerVoltageV.map { " · \($0) V" } ?? ""
                            miniStat(symbol: "powerplug.fill", label: "Current", value: "\(amps) A\(vStr)")
                        }
                    }

                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        if let sw = v.chargeSwitch {
                            WcChip(sw.isOn ? "Stop Charging" : "Start Charging", symbol: "bolt.circle.fill", active: sw.isOn, activeColor: t.accent2) {
                                app.toggleEntity(sw)
                            }
                        }
                        if let port = v.chargePortCover {
                            let open = port.state == "open"
                            WcChip(open ? "Close Port" : "Open Port", symbol: "ev.plug.dc.nacs", active: open) {
                                Task {
                                    try? await app.ha.callService(
                                        domain: port.domain,
                                        service: open ? "close_cover" : "open_cover",
                                        entityId: port.id
                                    )
                                }
                            }
                        }
                        if let cableLock = v.chargeCableLock {
                            let locked = cableLock.state == "locked"
                            WcChip(locked ? "Cable Locked" : "Cable Unlocked", symbol: locked ? "lock.fill" : "lock.open.fill", active: locked) {
                                if locked {
                                    confirmCableLockUnlock = cableLock
                                } else {
                                    Task {
                                        try? await app.ha.callService(
                                            domain: "lock",
                                            service: "lock",
                                            entityId: cableLock.id
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if let lim = v.chargeLimitNumber, let curVal = Double(lim.state) {
                        numberSliderRow(
                            title: "Charge Limit",
                            entity: lim,
                            value: curVal,
                            unit: "%",
                            fallbackMin: 50,
                            fallbackMax: 100
                        )
                    }

                    if let ampsNum = v.chargeCurrentNumber, let curVal = Double(ampsNum.state) {
                        numberSliderRow(
                            title: "Charge Amps",
                            entity: ampsNum,
                            value: curVal,
                            unit: " A",
                            fallbackMin: 5,
                            fallbackMax: 48
                        )
                    }
                }
            }
        }
    }

    // MARK: - Security & Closures

    @ViewBuilder
    private func securityClosuresCard(_ v: VehicleSnapshot) -> some View {
        let locked = v.lockEntity?.state == "locked"
        let openDoors = [
            v.frontDriverDoor?.isOn == true ? "FL" : nil,
            v.frontPassengerDoor?.isOn == true ? "FR" : nil,
            v.rearDriverDoor?.isOn == true ? "RL" : nil,
            v.rearPassengerDoor?.isOn == true ? "RR" : nil,
        ].compactMap { $0 }

        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Security & Closures") {
                    if v.userPresent == true {
                        StatusBadge(text: "OCCUPIED", color: t.amber)
                    } else if v.dashcamSensor?.isOn == true {
                        StatusBadge(text: "DASHCAM ON", color: t.accent2)
                    }
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    if let lock = v.lockEntity {
                        WcChip(
                            locked ? "Locked" : "Unlocked",
                            symbol: locked ? "lock.fill" : "lock.open.fill",
                            active: !locked,
                            activeColor: t.amber
                        ) {
                            if locked {
                                confirmLockToggle = true
                            } else {
                                Task { try? await app.ha.callService(domain: "lock", service: "lock", entityId: lock.id) }
                            }
                        }
                    }
                    if let sentry = v.sentrySwitch {
                        WcChip("Sentry", symbol: "eye.fill", active: sentry.isOn, activeColor: t.alert) {
                            app.toggleEntity(sentry)
                        }
                    }
                    if let win = v.windowsCover {
                        let isOpen = win.state == "open"
                        WcChip(isOpen ? "Close Windows" : "Vent Windows", symbol: "car.window.left", active: isOpen, activeColor: t.amber) {
                            confirmClosure = (
                                title: isOpen ? "Close all windows on \(v.name)?" : "Vent all windows on \(v.name)?",
                                entity: win,
                                service: isOpen ? "close_cover" : "open_cover"
                            )
                        }
                    }
                    if let frunk = v.frunkCover {
                        WcChip("Frunk", symbol: "car.top.door.front.left.open", active: frunk.state == "open", activeColor: t.amber) {
                            let isOpen = frunk.state == "open"
                            confirmClosure = (
                                title: isOpen ? "Close frunk on \(v.name)?" : "Open frunk on \(v.name)?",
                                entity: frunk,
                                service: isOpen ? "close_cover" : "open_cover"
                            )
                        }
                    }
                    if let trunk = v.trunkCover {
                        WcChip("Trunk", symbol: "car.top.door.rear.left.open", active: trunk.state == "open", activeColor: t.amber) {
                            let isOpen = trunk.state == "open"
                            confirmClosure = (
                                title: isOpen ? "Close trunk on \(v.name)?" : "Open trunk on \(v.name)?",
                                entity: trunk,
                                service: isOpen ? "close_cover" : "open_cover"
                            )
                        }
                    }
                }

                if !openDoors.isEmpty {
                    Text("Open doors: \(openDoors.joined(separator: ", "))")
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.amber)
                } else if v.frontDriverDoor != nil || v.frontPassengerDoor != nil {
                    Text("All doors closed")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkMuted)
                }
            }
        }
    }

    // MARK: - Climate & Comfort

    @ViewBuilder
    private func climateComfortCard(_ v: VehicleSnapshot, prefs: ResolvedUnitPrefs) -> some View {
        if v.climateEntity != nil || v.defrostSwitch != nil || !v.seatHeaters.isEmpty || v.steeringHeater != nil {
            WcCard(padding: 18) {
                VStack(alignment: .leading, spacing: 12) {
                    WcSectionHeader("Cabin Climate & Comfort") {
                        if v.preconditioning == true {
                            StatusBadge(text: "PRECONDITIONING", color: t.accent2)
                        }
                    }

                    if let clim = v.climateEntity {
                        let isOn = clim.available && clim.state != "off"
                        let eUnit = HouseUnits.isEntityFahrenheit(clim, haDefaultIsF: prefs.haIsFahrenheit) ? "°F" : "°C"
                        let bounds = HouseUnits.climateMinMaxStep(clim, haDefaultIsF: prefs.haIsFahrenheit)
                        let targetNative = clim.double("temperature") ?? ((bounds.min + bounds.max) / 2.0)

                        HStack {
                            Button {
                                let modes = clim.strings("hvac_modes")
                                let onMode = modes.first(where: { $0 != "off" }) ?? "heat_cool"
                                app.setClimateMode(clim, mode: isOn ? "off" : onMode)
                            } label: {
                                HStack(spacing: 8) {
                                    Image(systemName: isOn ? "fanblades.fill" : "power")
                                        .font(.system(size: 16, weight: .semibold))
                                    Text(isOn ? "Turn Off HVAC" : "Precondition Cabin")
                                        .font(WcFont.bodySmSemi)
                                }
                                .foregroundStyle(.white)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 10)
                                .background(Capsule().fill(isOn ? t.accent : t.sunken))
                            }
                            .buttonStyle(.plain)

                            Spacer()

                            HStack(spacing: 12) {
                                Button {
                                    let next = max(bounds.min, targetNative - bounds.step)
                                    app.setClimateTemp(clim, temp: next)
                                } label: {
                                    Image(systemName: "minus.circle.fill")
                                        .font(.system(size: 26))
                                        .foregroundStyle(t.inkMuted)
                                }
                                .buttonStyle(.plain)

                                Text(HouseUnits.formatEntityTemp(
                                    targetNative,
                                    entityUnit: eUnit,
                                    prefs: prefs,
                                    decimals: prefs.isFahrenheit ? 0 : 1
                                ))
                                .font(WcFont.headlineSm)
                                .foregroundStyle(t.ink)
                                .frame(minWidth: 54)

                                Button {
                                    let next = min(bounds.max, targetNative + bounds.step)
                                    app.setClimateTemp(clim, temp: next)
                                } label: {
                                    Image(systemName: "plus.circle.fill")
                                        .font(.system(size: 26))
                                        .foregroundStyle(t.accent)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        if let defrost = v.defrostSwitch {
                            WcChip("Defrost", symbol: "windshield.front.and.heat.waves", active: defrost.isOn, activeColor: t.amber) {
                                app.toggleEntity(defrost)
                            }
                        }
                        if let wheel = v.steeringHeater {
                            let active = wheel.isOn || !["off", "unavailable", "unknown", ""].contains(wheel.state.lowercased())
                            WcChip("Steering Heat", symbol: "steeringwheel.and.heat.waves", active: active, activeColor: t.amber) {
                                if wheel.domain == "switch" {
                                    app.toggleEntity(wheel)
                                } else {
                                    let opts = wheel.strings("options")
                                    let next = nextSelectOption(current: wheel.state, options: opts)
                                    Task {
                                        try? await app.ha.callService(
                                            domain: "select",
                                            service: "select_option",
                                            entityId: wheel.id,
                                            data: ["option": .string(next)]
                                        )
                                    }
                                }
                            }
                        }
                        ForEach(v.seatHeaters) { seat in
                            let active = !["off", "unavailable", "unknown", ""].contains(seat.state.lowercased())
                            let short = seat.name
                                .replacingOccurrences(of: v.name, with: "")
                                .replacingOccurrences(of: "Seat Heater", with: "Seat", options: .caseInsensitive)
                                .trimmingCharacters(in: .whitespacesAndNewlines)
                            WcChip("\(short.isEmpty ? "Seat" : short): \(seat.state.capitalized)", symbol: "carseat.left.and.heat.waves.fill", active: active, activeColor: t.amber) {
                                let opts = seat.strings("options")
                                let next = nextSelectOption(current: seat.state, options: opts)
                                Task {
                                    try? await app.ha.callService(
                                        domain: "select",
                                        service: "select_option",
                                        entityId: seat.id,
                                        data: ["option": .string(next)]
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Tire Pressures

    @ViewBuilder
    private func tiresCard(_ v: VehicleSnapshot) -> some View {
        let items = [v.tireFL, v.tireFR, v.tireRL, v.tireRR].compactMap { $0 }
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Tire Pressures")
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                    ForEach(items) { tire in
                        HStack {
                            Text(tire.label)
                                .font(WcFont.label)
                                .foregroundStyle(tire.warning ? t.alert : t.inkMuted)
                            Spacer()
                            Text(tire.pressure.map { "\(String(format: "%.1f", $0)) \(tire.unit)" } ?? "—")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(tire.warning ? t.alert : t.ink)
                        }
                        .padding(12)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .strokeBorder(tire.warning ? t.alert.opacity(0.6) : Color.clear, lineWidth: 1)
                        )
                    }
                }
            }
        }
    }

    // MARK: - Trip, Utilities & Actions

    @ViewBuilder
    private func tripAndActionsCard(_ v: VehicleSnapshot, prefs: ResolvedUnitPrefs) -> some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Actions & Location") {
                    if let upd = v.updateEntity, upd.isOn {
                        StatusBadge(text: "UPDATE READY", color: t.accent)
                    }
                }

                if let dest = v.destination, !dest.isEmpty {
                    let distStr = v.distanceToArrivalRaw.map {
                        let km = HouseUnits.distanceToKm($0, unit: v.rangeUnit, haDefaultIsMiles: prefs.isImperialDistance)
                        return " · \(HouseUnits.formatDistanceKm(km, imperial: prefs.isImperialDistance, decimals: 1))"
                    } ?? ""
                    let arrSoc = v.socAtArrival.map { " · \($0)% on arrival" } ?? ""
                    Text("Route: \(dest)\(distStr)\(arrSoc)")
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.accent)
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    if let wake = v.wakeButton {
                        WcChip("Wake", symbol: "bolt.horizontal.fill") {
                            app.pressButton(wake.id)
                            app.showToast("Waking \(v.name)…")
                        }
                    }
                    if let flash = v.flashButton {
                        WcChip("Flash Lights", symbol: "headlight.high.beam.fill") {
                            app.pressButton(flash.id)
                            app.showToast("Flashed lights")
                        }
                    }
                    if let honk = v.honkButton {
                        WcChip("Honk", symbol: "speaker.wave.3.fill") {
                            confirmHonk = true
                            _ = honk
                        }
                    }
                    if let homeLink = v.homelinkButton {
                        WcChip("HomeLink", symbol: "garage") {
                            app.pressButton(homeLink.id)
                        }
                    }
                    if !app.shouldHideExactGps,
                       let lat = v.locationTracker?.double("latitude"),
                       let lon = v.locationTracker?.double("longitude"),
                       let url = URL(string: "https://maps.apple.com/?ll=\(lat),\(lon)&q=\(v.name.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "Vehicle")") {
                        WcChip("Open in Maps", symbol: "map.fill") {
                            openURL(url)
                        }
                    }
                }
            }
        }
    }

    // MARK: - Helpers

    private func miniStat(symbol: String, label: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 4) {
                Image(systemName: symbol).font(.system(size: 11, weight: .semibold)).foregroundStyle(t.accent)
                Text(label.uppercased()).font(WcFont.micro).foregroundStyle(t.inkDim)
            }
            Text(value).font(WcFont.bodySmSemi).foregroundStyle(t.ink).lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(10)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
    }

    @ViewBuilder
    private func numberSliderRow(title: String, entity: Entity, value: Double, unit: String, fallbackMin: Double, fallbackMax: Double) -> some View {
        let minV = entity.double("min") ?? fallbackMin
        let maxV = max(entity.double("max") ?? fallbackMax, minV + 1)
        let stepV = max(entity.double("step") ?? 1, 1)
        VStack(alignment: .leading, spacing: 4) {
            HStack { Text(title).font(WcFont.bodySm).foregroundStyle(t.inkMuted); Spacer(); Text("\(Int(value.rounded()))\(unit)").font(WcFont.bodySmSemi).foregroundStyle(t.ink) }
            HStack(spacing: 8) {
                Button { app.setNumber(entity.id, value: max(minV, value - stepV)) } label: { Image(systemName: "minus.circle.fill").font(.system(size: 20)).foregroundStyle(t.inkMuted) }.buttonStyle(.plain)
                Spacer()
                Button { app.setNumber(entity.id, value: min(maxV, value + stepV)) } label: { Image(systemName: "plus.circle.fill").font(.system(size: 20)).foregroundStyle(t.accent) }.buttonStyle(.plain)
            }
        }
        .padding(10).background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
    }

    private func nextSelectOption(current: String, options: [String]) -> String {
        guard !options.isEmpty else { return current == "off" ? "low" : "off" }
        if let idx = options.firstIndex(where: { $0.caseInsensitiveCompare(current) == .orderedSame }) {
            return options[(idx + 1) % options.count]
        }
        return options[0]
    }
}

private struct HaProxyAsyncImage: View {
    @Environment(AppState.self) private var app
    let path: String
    @State private var uiImage: UIImage?

    var body: some View {
        Group {
            if let uiImage {
                Image(uiImage: uiImage)
                    .resizable()
                    .scaledToFit()
            } else {
                ProgressView()
            }
        }
        .task(id: path) {
            guard !path.isEmpty else { return }
            if let data = try? await app.ha.proxyImage(path: path), let img = UIImage(data: data) {
                uiImage = img
            }
        }
    }
}

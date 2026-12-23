#if canImport(CarPlay)
import CarPlay
import Foundation
import HouseCore
import UIKit

/// Apple CarPlay scene delegate providing 4 persistent tabs (**Home**, **Doors & Gates**,
/// **Climate & EV**, and **Announce**) with in-place `updateSections` refresh so tab/scroll
/// state never resets, unit-aware `HouseUnits` formatting, and Arrival Choreography parity
/// with Android Auto.
///
/// Note: Running on physical CarPlay head units requires an Apple-approved CarPlay entitlement
/// (`com.apple.developer.carplay-*`) in `HouseConsole.entitlements` and matching provisioning.
@MainActor
final class CarPlaySceneDelegate: UIResponder, CPTemplateApplicationSceneDelegate {
    private var interfaceController: CPInterfaceController?
    private var refreshTask: Task<Void, Never>?
    private var showingTabBar = false
    private var homeTemplate: CPListTemplate?
    private var entryTemplate: CPListTemplate?
    private var climateEvTemplate: CPListTemplate?
    private var announceTemplate: CPListTemplate?

    nonisolated func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didConnect interfaceController: CPInterfaceController
    ) {
        MainActor.assumeIsolated {
            self.connect(interfaceController)
        }
    }

    nonisolated func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didDisconnectInterfaceController interfaceController: CPInterfaceController
    ) {
        MainActor.assumeIsolated {
            self.disconnect()
        }
    }

    private func connect(_ controller: CPInterfaceController) {
        interfaceController = controller
        showingTabBar = false
        applyTemplates(animated: true)
        refreshTask?.cancel()
        refreshTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 4_000_000_000)
                guard !Task.isCancelled, let self, self.interfaceController != nil else { break }
                self.applyTemplates(animated: false)
            }
        }
    }

    private func disconnect() {
        refreshTask?.cancel()
        refreshTask = nil
        interfaceController = nil
        showingTabBar = false
        homeTemplate = nil
        entryTemplate = nil
        climateEvTemplate = nil
        announceTemplate = nil
    }

    private func applyTemplates(animated: Bool) {
        guard let controller = interfaceController else { return }
        guard let app = AppState.shared, app.signedIn else {
            showingTabBar = false
            homeTemplate = nil
            entryTemplate = nil
            climateEvTemplate = nil
            announceTemplate = nil
            let signIn = CPInformationTemplate(
                title: "House Console",
                layout: .leading,
                items: [
                    CPInformationItem(
                        title: "Sign in on iPhone",
                        detail: "Open House Console on your iPhone to finish connecting to Home Assistant."
                    ),
                ],
                actions: []
            )
            controller.setRootTemplate(signIn, animated: animated, completion: nil)
            return
        }
        if app.isRestrictedSession {
            showingTabBar = false
            homeTemplate = nil
            entryTemplate = nil
            climateEvTemplate = nil
            announceTemplate = nil
            let locked = CPInformationTemplate(
                title: "House Console",
                layout: .leading,
                items: [
                    CPInformationItem(
                        title: "Access Locked",
                        detail: "CarPlay home controls are disabled in child or guest sessions."
                    ),
                ],
                actions: []
            )
            controller.setRootTemplate(locked, animated: animated, completion: nil)
            return
        }
        guard app.haState.isAdmin || app.haState.policyReady else {
            showingTabBar = false
            homeTemplate = nil
            entryTemplate = nil
            climateEvTemplate = nil
            announceTemplate = nil
            let connecting = CPInformationTemplate(
                title: "House Console",
                layout: .leading,
                items: [
                    CPInformationItem(
                        title: "Connecting to your home…",
                        detail: "Waiting for Home Assistant before showing home controls."
                    ),
                ],
                actions: []
            )
            controller.setRootTemplate(connecting, animated: animated, completion: nil)
            return
        }

        let homeSections = buildHomeSections(app: app)
        let entrySections = buildEntrySections(app: app)
        let climateEvSections = buildClimateAndEvSections(app: app)
        let announceSections = buildAnnounceSections(app: app)

        if showingTabBar,
           let homeTemplate,
           let entryTemplate,
           let climateEvTemplate,
           let announceTemplate {
            homeTemplate.updateSections(homeSections)
            entryTemplate.updateSections(entrySections)
            climateEvTemplate.updateSections(climateEvSections)
            announceTemplate.updateSections(announceSections)
            return
        }

        let homeTab = CPListTemplate(title: app.homeName, sections: homeSections)
        homeTab.tabTitle = "Home"
        homeTab.tabImage = UIImage(systemName: "house.fill")

        let entryTab = CPListTemplate(title: "Doors & Gates", sections: entrySections)
        entryTab.tabTitle = "Doors & Gates"
        entryTab.tabImage = UIImage(systemName: "door.garage.closed")

        let climateEvTab = CPListTemplate(title: "Climate & EV", sections: climateEvSections)
        climateEvTab.tabTitle = "Climate & EV"
        climateEvTab.tabImage = UIImage(systemName: "bolt.car.fill")

        let announceTab = CPListTemplate(title: "Announce Home", sections: announceSections)
        announceTab.tabTitle = "Announce"
        announceTab.tabImage = UIImage(systemName: "megaphone.fill")

        self.homeTemplate = homeTab
        self.entryTemplate = entryTab
        self.climateEvTemplate = climateEvTab
        self.announceTemplate = announceTab
        self.showingTabBar = true
        let maxTabs = max(1, CPTabBarTemplate.maximumTabCount)
        let root = CPTabBarTemplate(templates: Array([homeTab, entryTab, climateEvTab, announceTab].prefix(maxTabs)))
        controller.setRootTemplate(root, animated: animated, completion: nil)
    }

    private func cappedListSection(_ items: [CPListItem]) -> [CPListSection] {
        let limit = max(1, CPListTemplate.maximumItemCount)
        return [CPListSection(items: Array(items.prefix(limit)))]
    }

    private func buildHomeSections(app: AppState) -> [CPListSection] {
        let ents = app.visibleEntities
        var items: [CPListItem] = []

        if let lock = EntityResolver.primaryLock(config: app.config, entities: ents) {
            let locked = lock.state == "locked"
            let item = CPListItem(
                text: lock.name,
                detailText: locked ? "Locked · Confirm to unlock" : "Unlocked · Tap to lock",
                image: UIImage(systemName: locked ? "lock.fill" : "lock.open.fill")
            )
            item.handler = { [weak self, weak app] _, completion in
                guard let app else { completion(); return }
                if locked {
                    self?.presentSecurityConfirm(
                        title: "Unlock \(lock.name)?",
                        confirmLabel: "Unlock",
                        app: app
                    ) {
                        try? await app.ha.callService(domain: "lock", service: "unlock", entityId: lock.id)
                    }
                    completion()
                } else {
                    Task { @MainActor in
                        try? await app.ha.callService(domain: "lock", service: "lock", entityId: lock.id)
                        completion()
                    }
                }
            }
            items.append(item)
        }

        let hour = app.homeCalendar.component(.hour, from: Date())
        let arrivePlan = HouseholdLivingEngine.buildArrivalChoreography(
            config: app.config,
            entities: ents,
            isFirstHome: true,
            hourOfDay: hour
        )
        if !arrivePlan.calls.isEmpty {
            let arriveItem = CPListItem(
                text: "I'm Arriving Home",
                detailText: arrivePlan.label,
                image: UIImage(systemName: "figure.walk.arrival")
            )
            arriveItem.handler = { [weak app] _, completion in
                guard let app else { completion(); return }
                Task { @MainActor in
                    await app.ha.executeServiceCalls(arrivePlan.calls)
                    completion()
                }
            }
            items.append(arriveItem)
        }

        let lightsItem = CPListItem(
            text: "All Lights Off",
            detailText: "Turn off active indoor lights",
            image: UIImage(systemName: "lightbulb.slash.fill")
        )
        lightsItem.handler = { [weak app] _, completion in
            app?.turnOffAllLights()
            completion()
        }
        items.append(lightsItem)

        let preFlight = HouseholdLivingEngine.evaluatePreFlightCheck(config: app.config, entities: ents)
        let pfItem = CPListItem(
            text: preFlight.allClear ? "Home All Clear" : "Secure Leaving Checklist",
            detailText: preFlight.headline,
            image: UIImage(systemName: preFlight.allClear ? "checkmark.shield.fill" : "exclamationmark.shield.fill")
        )
        if !preFlight.allClear && !preFlight.allFixCalls.isEmpty {
            pfItem.handler = { [weak app] _, completion in
                guard let app else { completion(); return }
                Task { @MainActor in
                    await app.ha.executeServiceCalls(preFlight.allFixCalls)
                    completion()
                }
            }
        }
        items.append(pfItem)

        return cappedListSection(items)
    }

    private func buildEntrySections(app: AppState) -> [CPListSection] {
        let ents = app.visibleEntities
        var items: [CPListItem] = []

        let covers = ents.values
            .filter { e in
                guard e.domain == "cover", e.available, !EntityResolver.isEvEntity(config: app.config, entityId: e.id) else { return false }
                let dc = (e.str("device_class") ?? "").lowercased()
                return dc == "garage" || dc == "gate" || e.id.lowercased().contains("garage") || e.id.lowercased().contains("gate")
            }
            .sorted { $0.name < $1.name }

        for cov in covers {
            let isOpen = cov.state == "open" || cov.state == "opening"
            let item = CPListItem(
                text: cov.name,
                detailText: isOpen ? "Open · Tap to close" : "Closed · Confirm to open",
                image: UIImage(systemName: isOpen ? "door.garage.open" : "door.garage.closed")
            )
            item.handler = { [weak self, weak app] _, completion in
                guard let app else { completion(); return }
                if isOpen {
                    app.controlCover(cov, service: "close_cover")
                } else {
                    self?.presentSecurityConfirm(
                        title: "Open \(cov.name)?",
                        confirmLabel: "Open",
                        app: app
                    ) {
                        app.controlCover(cov, service: "open_cover")
                    }
                }
                completion()
            }
            items.append(item)
        }

        let locks = ents.values
            .filter { $0.domain == "lock" && $0.available && !EntityResolver.isEvEntity(config: app.config, entityId: $0.id) }
            .sorted { $0.name < $1.name }
        for lk in locks {
            let locked = lk.state == "locked"
            let item = CPListItem(
                text: lk.name,
                detailText: locked ? "Locked · Confirm to unlock" : "Unlocked · Tap to lock",
                image: UIImage(systemName: locked ? "lock.fill" : "lock.open.fill")
            )
            item.handler = { [weak self, weak app] _, completion in
                guard let app else { completion(); return }
                if locked {
                    self?.presentSecurityConfirm(
                        title: "Unlock \(lk.name)?",
                        confirmLabel: "Unlock",
                        app: app
                    ) {
                        try? await app.ha.callService(domain: "lock", service: "unlock", entityId: lk.id)
                    }
                    completion()
                } else {
                    Task { @MainActor in
                        try? await app.ha.callService(domain: "lock", service: "lock", entityId: lk.id)
                        completion()
                    }
                }
            }
            items.append(item)
        }

        return cappedListSection(items)
    }

    private func isSelfAwayFromHome(app: AppState) -> Bool {
        guard let pid = app.selfPersonId, let p = app.visibleEntities[pid] else { return false }
        let st = p.state.lowercased()
        return st == "not_home" || st == "away"
    }

    private func presentSecurityConfirm(
        title: String,
        confirmLabel: String,
        app: AppState,
        action: @escaping @MainActor () async -> Void
    ) {
        guard let controller = interfaceController else { return }
        if isSelfAwayFromHome(app: app) {
            let awayOk = CPAlertAction(title: "OK", style: .default) { [weak self] _ in
                self?.interfaceController?.dismissTemplate(animated: true, completion: nil)
            }
            let awayAlert = CPAlertTemplate(
                titleVariants: ["Away from home — unlock or open from your iPhone after verifying."],
                actions: [awayOk]
            )
            controller.presentTemplate(awayAlert, animated: true, completion: nil)
            return
        }
        let confirm = CPAlertAction(title: confirmLabel, style: .destructive) { [weak self, weak app] _ in
            self?.interfaceController?.dismissTemplate(animated: true, completion: nil)
            guard let app,
                  app.signedIn,
                  !app.isRestrictedSession,
                  app.haState.isAdmin || app.haState.policyReady else { return }
            Task { @MainActor in
                await action()
            }
        }
        let cancel = CPAlertAction(title: "Cancel", style: .cancel) { [weak self] _ in
            self?.interfaceController?.dismissTemplate(animated: true, completion: nil)
        }
        let alert = CPAlertTemplate(titleVariants: [title], actions: [confirm, cancel])
        controller.presentTemplate(alert, animated: true, completion: nil)
    }

    private func buildClimateAndEvSections(app: AppState) -> [CPListSection] {
        let ents = app.visibleEntities
        let prefs = app.unitPrefs
        var items: [CPListItem] = []

        let energy = EnergySnapshot.from(config: app.config, entities: ents)
        for ev in energy.vehicles {
            let pct = ev.battery.map { "\(Int($0.rounded()))%" } ?? "—"
            let range = ev.range.map { raw -> String in
                let km = HouseUnits.distanceToKm(raw, unit: ev.rangeUnit, haDefaultIsMiles: prefs.isImperialDistance && (ev.rangeUnit ?? "").isEmpty)
                return " · \(HouseUnits.formatDistanceKm(km, imperial: prefs.isImperialDistance))"
            } ?? ""
            let kw = ev.kw.map { String(format: " · %.1f kW", $0) } ?? ""
            let item = CPListItem(
                text: ev.name,
                detailText: "\(pct)\(range)\(kw)",
                image: UIImage(systemName: "bolt.car.fill")
            )
            items.append(item)
        }

        let climates = ents.values
            .filter { $0.domain == "climate" && $0.available && !EntityResolver.isEvEntity(config: app.config, entityId: $0.id) }
            .sorted { $0.name < $1.name }
            .prefix(6)
        for cl in climates {
            let unit = cl.str("temperature_unit") ?? cl.str("unit_of_measurement")
            let isF = ClimateIntelligence.climateEntityIsFahrenheit(cl, haDefaultIsF: prefs.haIsFahrenheit)
            let curC = cl.double("current_temperature").map { HouseUnits.tempToC($0, entityUnit: unit, haDefaultIsF: isF) }
            let targetC = cl.double("temperature").map { HouseUnits.tempToC($0, entityUnit: unit, haDefaultIsF: isF) }
            let cur = curC.map { HouseUnits.formatCanonicalTempC($0, prefs: prefs, decimals: 0, includeUnit: true) } ?? cl.state.capitalized
            let target = targetC.map { " → \(HouseUnits.formatCanonicalTempC($0, prefs: prefs, decimals: 0, includeUnit: true))" } ?? ""
            let isOff = cl.state.caseInsensitiveCompare("off") == .orderedSame
            let item = CPListItem(
                text: cl.name,
                detailText: "\(cur)\(target) · \(cl.state.capitalized)",
                image: UIImage(systemName: isOff ? "power" : "thermometer.medium")
            )
            item.handler = { [weak app] _, completion in
                guard let app else { completion(); return }
                let modes = cl.strings("hvac_modes").map { $0.lowercased() }
                let nextMode = isOff ? (modes.first { $0 != "off" } ?? "heat_cool") : "off"
                app.setClimateMode(cl, mode: nextMode)
                completion()
            }
            items.append(item)
        }

        return cappedListSection(items)
    }

    private func buildAnnounceSections(app: AppState) -> [CPListSection] {
        let presets = [
            "I'm 5 minutes away from home.",
            "Could someone open the garage door?",
            "I've arrived home safely.",
            "Heading out now, see you soon.",
        ]
        let items = presets.map { phrase in
            let item = CPListItem(
                text: phrase,
                detailText: "Tap to announce on home speakers",
                image: UIImage(systemName: "waveform.and.mic")
            )
            item.handler = { [weak app] _, completion in
                guard let app else { completion(); return }
                Task { @MainActor in
                    let ents = app.visibleEntities
                    let tts = EntityResolver.primaryTtsEntity(entities: ents)
                    let speakers = EntityResolver.intercomSpeakers(
                        config: app.config,
                        entities: ents,
                        platformOf: app.haState.platformOf,
                        deviceOf: app.haState.deviceOf,
                        areaOf: app.haState.areaOf,
                        includeGroups: false
                    )
                    if let tts, let targetSpeaker = speakers.first {
                        try? await app.ha.callService(
                            domain: "tts",
                            service: "speak",
                            entityId: tts.id,
                            data: [
                                "media_player_entity_id": .string(targetSpeaker.id),
                                "message": .string(phrase),
                            ]
                        )
                    }
                    completion()
                }
            }
            return item
        }
        return cappedListSection(items)
    }
}
#endif

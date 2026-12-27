import CoreLocation
import Foundation
import Observation
import SwiftUI
import UIKit
import UserNotifications
import WebKit
import WidgetKit
import HouseCore
#if canImport(ActivityKit)
import ActivityKit
#endif

struct UndoAction: Identifiable, Sendable {
    let id = UUID()
    let label: String
    let restoreCalls: [ServiceCallSpec]
    let expiresAt: Date
}

@MainActor
@Observable
final class AppState {
    static weak var shared: AppState?

    // MARK: - Core Services
    let secrets: SecretStore
    let configStore: AppConfigStore
    let endpoints: Endpoints
    let auth: HaAuth
    let ha: HaSocket
    let recencyStore: EntityRecencyStore
    let habitTracker: HabitTracker
    let planRepo: PlanRepo
    let widgetSnapshotStore: WidgetSnapshotStore
    let intercomAudio = IntercomAudioEngine()
    let oauthCoordinator = OAuthSessionCoordinator()
    let watchBridge = WatchConnectivityBridge()
    private let networkObserver = NetworkChangeObserver()
    private let defaults = UserDefaults.standard

    // MARK: - Live State
    var config: AppConfig {
        didSet { rebuildDerivedCaches() }
    }
    var haState = HaStateSnapshot() {
        didSet { rebuildDerivedCaches() }
    }
    var signedIn: Bool = false
    var authError: String?
    var activeEndpointLabel: String = ""

    // MARK: - Cached Derived Projections (rebuilt once per haState / config update)
    private(set) var activeAccessPolicy: UserAccessPolicy? = nil
    private(set) var selfPersonId: String? = nil
    private(set) var selfPersonRole: PersonRole = .unspecified
    private(set) var visibleAreas: [Area] = []
    private(set) var visibleEntities: [String: Entity] = [:]
    private(set) var areaSummaries: [AreaSummary] = []
    private(set) var lightRooms: [LightRoom] = []
    private(set) var allIndividualLights: [Entity] = []
    private(set) var lightsOnCount: Int = 0
    private(set) var houseClimates: [Entity] = []
    private(set) var houseCovers: [Entity] = []
    private(set) var tabBadges: [ConsoleTab: Int] = [:]
    private(set) var mouldRisks: [ClimateIntelligence.RoomMouldRisk] = []
    private(set) var mouldDismissRevision: Int = 0
    private(set) var tariffClimateAdvice: ClimateIntelligence.TariffClimateAdvice? = nil

    var visibleMouldRisks: [ClimateIntelligence.RoomMouldRisk] {
        _ = mouldDismissRevision
        let now = Date().timeIntervalSince1970
        return mouldRisks.filter {
            UserDefaults.standard.double(forKey: "mould_dismissed_\($0.areaId)") <= now
        }
    }

    func dismissMouldRisk(_ areaId: String) {
        UserDefaults.standard.set(Date().timeIntervalSince1970 + 86_400, forKey: "mould_dismissed_\(areaId)")
        mouldDismissRevision &+= 1
    }

    var homeCalendar: Calendar {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = haState.homeTimeZone
        return cal
    }

    // MARK: - Navigation & Modal State
    var activeTab: ConsoleTab = .overview
    var focusedAreaId: String?
    var roomsSubView: String = SpaceMigration.subviewRooms
    var familySubView: String = SpaceMigration.subviewFamily
    var securitySubView: String = SpaceMigration.subviewSecurity
    var climateSubView: String = SpaceMigration.subviewClimate
    var energySubView: String = SpaceMigration.subviewEnergy
    var manageSubView: String = SpaceMigration.subviewDevices
    var open3DHouse: Bool = false
    var showSettings: Bool = false
    var showSetupWizard: Bool = false
    var setupInitialStep: Int = 0
    var showQuickSearch: Bool = false
    var showAssistant: Bool = false
    var assistantInitialSection: String?
    var showIntercom: Bool = false
    var showFamilyMessages: Bool = false
    var familyChatInitialPeerId: String?
    var showTimersAlarms: Bool = false
    var showAmbientMode: Bool = false
    var showLivingModesHub: Bool = false
    var showBatonsSheet: Bool = false
    var showPreFlightSheet: Bool = false
    var showHomeSwitcher: Bool = false
    var showGuestWelcomePack: Bool = false
    var showCustomizeOverview: Bool = false
    var showDoorbellSettings: Bool = false
    var activeDoorbellCallCamera: Entity? = nil
    var doorbellCallIsRinging: Bool = false
    var careHomeGlances: [HousingModesEngine.CareHomeGlance] = []

    // MARK: - Local Device Preferences
    var themeMode: ThemeMode {
        didSet { defaults.set(themeMode.rawValue, forKey: Self.themeKey) }
    }
    var tabOrder: [ConsoleTab] {
        didSet { defaults.set(tabOrder.map(\.rawValue), forKey: Self.tabOrderKey) }
    }
    var overviewOrder: [OverviewCardId] {
        didSet { defaults.set(overviewOrder.map(\.rawValue), forKey: Self.overviewOrderKey) }
    }
    var hiddenOverviewCards: Set<OverviewCardId> {
        didSet { defaults.set(hiddenOverviewCards.map(\.rawValue), forKey: Self.overviewHiddenKey) }
    }
    var tabSortModes: [String: TabSortMode] {
        didSet {
            let raw = tabSortModes.mapValues(\.rawValue)
            defaults.set(raw, forKey: Self.tabSortKey)
        }
    }
    var keepScreenAwake: Bool {
        didSet {
            defaults.set(keepScreenAwake, forKey: Self.keepAwakeKey)
            UIApplication.shared.isIdleTimerDisabled = keepScreenAwake || showAmbientMode
        }
    }
    var ambientIdleMinutes: Int {
        didSet {
            defaults.set(ambientIdleMinutes, forKey: Self.ambientIdleKey)
            resetAmbientIdleTimer()
        }
    }
    var localAlarms: [LocalAlarm] {
        didSet { persistLocalAlarms() }
    }

    // MARK: - Phase 4 Live Feeds
    var recentIntercoms: [IntercomEvent] = []
    var activeIncomingIntercom: IntercomEvent?
    var activeIncomingFamilyMessage: FamilyMessage?
    var familyReadByThread: [String: Int64] = [:]
    var habitSuggestions: [HabitSuggestion] = []

    // MARK: - Optional Room Plan Cache State
    var homePlan: HomePlan?
    var modelError: String?
    var isRefreshing3D: Bool = false
    var focus3DRoomId: String?

    // MARK: - Recency Mirrors (for @Observable reactivity)
    var recencyTouches: [String: Double] = [:]
    var recencyHistoryTimes: [String: Double] = [:]

    // MARK: - 6-Second Undo & Toast Feedback
    var undoAction: UndoAction?
    var toastMessage: String?

    // MARK: - Magical Home (#1 Predictive Learning & #6 Fridge Shopping Items)
    var predictiveLearning: [String: PredictiveActionEngine.ActionLearningEntry] = [:]
    var fridgeShoppingItems: [String] = []

    private var stateTask: Task<Void, Never>?
    private var configTask: Task<Void, Never>?
    private var intercomTask: Task<Void, Never>?
    private var habitTask: Task<Void, Never>?
    private var incomingBannerTask: Task<Void, Never>?
    private var incomingFamilyMsgTask: Task<Void, Never>?
    private let familySessionStartMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    private var seenFamilyMsgIds: Set<String> = []
    private var idleAmbientTask: Task<Void, Never>?
    private var climateOverrideTask: Task<Void, Never>?
    private var careHomePollTask: Task<Void, Never>?
    private var undoTask: Task<Void, Never>?
    private var toastTask: Task<Void, Never>?
    private var recencyHistoryFetched = false
    private var threeDBootstrapped = false
    @ObservationIgnored private var lastWidgetSyncAt: Date = .distantPast
    @ObservationIgnored private var lastWidgetReloadAt: Date = .distantPast
    @ObservationIgnored private var lastAccessUserId: String? = nil
    @ObservationIgnored private var lastAccessIsAdmin: Bool = false
    @ObservationIgnored private var lastAccessPolicies: [UserAccessPolicy] = []
    @ObservationIgnored private var lastAccessRole: PersonRole? = nil
    @ObservationIgnored private var doorbellChimeHydrated: Bool = false
    @ObservationIgnored private var lastDoorbellChimeState: String? = nil
    @ObservationIgnored private var geofenceInsideHome: Bool? = nil
    @ObservationIgnored private var lastGeofenceExitNotifyAt: Date = .distantPast
    @ObservationIgnored private var lastGeofenceEnterNotifyAt: Date = .distantPast
    @ObservationIgnored private var geofenceCoordinator: HomeGeofenceCoordinator?

    private static let isoDayFormatter: DateFormatter = {
        let fmt = DateFormatter()
        fmt.locale = Locale(identifier: "en_US_POSIX")
        fmt.dateFormat = "yyyy-MM-dd"
        return fmt
    }()

    private static let themeKey = "house_console.theme_mode"
    private static let tabOrderKey = "house_console.tab_order"
    private static let overviewOrderKey = "house_console.overview_order"
    private static let overviewHiddenKey = "house_console.overview_hidden"
    private static let tabSortKey = "house_console.tab_sort_modes"
    private static let keepAwakeKey = "house_console.keep_awake"
    private static let ambientIdleKey = "house_console.ambient_idle_min"
    private static let localAlarmsKey = "house_console.local_alarms.json"
    private static let familyReadsKey = "house_console.family_chat_reads.json"
    private static let predictiveLearningKey = "house_console.predictive_learning.json"

    init() {
        let secrets = KeychainSecretStore(accessGroup: HouseSharedGroup.keychainAccessGroup)
        let kv = UserDefaultsKeyValueStore(suiteName: HouseSharedGroup.suiteName)
        let http = URLSessionHTTPTransport()
        let ws = URLSessionWebSocketTransport()

        let store = AppConfigStore(store: kv, secrets: secrets)
        let endpoints = Endpoints(configStore: store, http: http)
        let auth = HaAuth(http: http, secrets: secrets, configStore: store, authScheme: Self.authScheme)
        let recency = EntityRecencyStore(store: kv)
        let habits = HabitTracker(store: kv)
        let widgetSnapshotStore = WidgetSnapshotStore(store: kv)

        let appSupportDir = FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)
            .first ?? FileManager.default.temporaryDirectory

        let cacheURL = appSupportDir.appendingPathComponent("ha-cache.json")
        let planURL = appSupportDir.appendingPathComponent("home-plan.json")

        let ha = HaSocket(http: http, wsTransport: ws, auth: auth, endpoints: endpoints, cacheFileURL: cacheURL)
        let planRepo = PlanRepo(fileURL: planURL, http: http, auth: auth, endpoints: endpoints)

        self.secrets = secrets
        self.configStore = store
        self.endpoints = endpoints
        self.auth = auth
        self.ha = ha
        self.recencyStore = recency
        self.habitTracker = habits
        self.planRepo = planRepo
        self.widgetSnapshotStore = widgetSnapshotStore
        self.config = store.current
        self.recencyTouches = recency.touches
        self.habitSuggestions = habits.suggestions()

        let savedTheme = UserDefaults.standard.string(forKey: Self.themeKey).flatMap(ThemeMode.init(rawValue:))
        self.themeMode = savedTheme ?? .auto

        let savedOrder = UserDefaults.standard.stringArray(forKey: Self.tabOrderKey) ?? []
        self.tabOrder = ConsoleTab.normalizedOrder(savedOrder)

        let savedOverviewOrder = UserDefaults.standard.stringArray(forKey: Self.overviewOrderKey) ?? []
        self.overviewOrder = OverviewCardId.normalizedOrder(savedOverviewOrder)

        let savedOverviewHidden = UserDefaults.standard.stringArray(forKey: Self.overviewHiddenKey) ?? []
        self.hiddenOverviewCards = OverviewCardId.normalizedHidden(savedOverviewHidden)

        let savedSorts = UserDefaults.standard.dictionary(forKey: Self.tabSortKey) as? [String: String] ?? [:]
        self.tabSortModes = savedSorts.mapValues { TabSortMode.fromPref($0) }

        self.keepScreenAwake = UserDefaults.standard.bool(forKey: Self.keepAwakeKey)
        self.ambientIdleMinutes = UserDefaults.standard.integer(forKey: Self.ambientIdleKey)

        if let rawAlarms = UserDefaults.standard.string(forKey: Self.localAlarmsKey),
           let data = rawAlarms.data(using: .utf8),
           let decoded = try? JSONDecoder().decode([LocalAlarm].self, from: data) {
            self.localAlarms = decoded
        } else {
            self.localAlarms = []
        }

        if let rawReads = UserDefaults.standard.string(forKey: Self.familyReadsKey),
           let data = rawReads.data(using: .utf8),
           let decoded = try? JSONDecoder().decode([String: Int64].self, from: data) {
            self.familyReadByThread = decoded
        }

        if let rawLearning = UserDefaults.standard.string(forKey: Self.predictiveLearningKey),
           let data = rawLearning.data(using: .utf8),
           let decoded = try? JSONDecoder().decode([String: PredictiveActionEngine.ActionLearningEntry].self, from: data) {
            self.predictiveLearning = decoded
        }

        Self.shared = self
        rebuildDerivedCaches()
        startObservers()
        startClimateOverrideLoop()
        startCareHomePollLoop()
        let geo = HomeGeofenceCoordinator { [weak self] loc in
            self?.handleGeofenceLocation(loc)
        }
        self.geofenceCoordinator = geo
        watchBridge.start { [weak self] in
            await self?.syncToAppleWatch(force: true)
        }
        resetAmbientIdleTimer()
    }

    func pauseBackgroundPolls() {
        climateOverrideTask?.cancel()
        climateOverrideTask = nil
        careHomePollTask?.cancel()
        careHomePollTask = nil
    }

    func resumeBackgroundPolls() {
        if climateOverrideTask == nil {
            startClimateOverrideLoop()
        }
        if careHomePollTask == nil {
            startCareHomePollLoop()
        }
    }

    static var authScheme: String {
        #if DEBUG
        return "housecontrol-debug"
        #else
        return "housecontrol"
        #endif
    }

    // MARK: - Derived State

    func resolvedTokens(systemScheme: ColorScheme = .dark, increasedContrast: Bool = false) -> WcTokens {
        let useHighContrast: Bool = {
            switch config.highContrastMode {
            case AppConfig.contrastHigh: return true
            case AppConfig.contrastStandard: return false
            default: return increasedContrast
            }
        }()
        return WcTokens.resolve(
            mode: themeMode,
            sunEntity: haState.entities["sun.sun"],
            systemScheme: systemScheme,
            highContrast: useHighContrast
        )
    }

    var resolvedTokens: WcTokens {
        resolvedTokens(systemScheme: .dark)
    }

    // MARK: - House Brain Activity Log

    var brainLog: [BrainLogEntry] {
        haState.brainLog
    }

    var brainStatusSummary: String {
        BrainLogSync.brainStatusSummary(entities: haState.entities)
    }

    func openBrainLog() {
        assistantInitialSection = "Brain Log"
        showAssistant = true
        Task { await refreshBrainLog() }
    }

    func refreshBrainLog() async {
        _ = await ha.loadBrainLog()
    }

    func undoBrainEntry(_ entry: BrainLogEntry) {
        let calls = entry.undo.map { $0.toServiceCallSpec() }
        guard !calls.isEmpty else { return }
        executeServiceCalls(calls, undoLabel: "Undo \(entry.title)")
    }

    // MARK: - Family Direct & Group Messaging

    var familyMessages: [FamilyMessage] {
        haState.familyMessages
    }

    var familySenderId: String {
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        if !isPad, let selfId = selfPersonId, !selfId.isEmpty { return selfId }
        if isPad { return FamilyMessaging.homeId }
        if let selfId = selfPersonId, !selfId.isEmpty { return selfId }
        return FamilyMessaging.homeId
    }

    var familySenderName: String {
        let id = familySenderId
        if id == FamilyMessaging.homeId {
            return UIDevice.current.userInterfaceIdiom == .pad ? "Home iPad" : intercomAudio.senderName
        }
        return haState.entities[id]?.name.nilIfBlank
            ?? haState.currentUser?.name.nilIfBlank
            ?? intercomAudio.senderName
    }

    var totalUnreadFamilyMessages: Int {
        FamilyMessaging.totalUnreadCount(
            in: familyMessages,
            selfId: familySenderId,
            lastReadByThread: familyReadByThread,
            thisDeviceId: intercomAudio.deviceId,
            isTabletMode: UIDevice.current.userInterfaceIdiom == .pad
        )
    }

    func openFamilyChat(peerId: String? = nil) {
        familyChatInitialPeerId = peerId
        showFamilyMessages = true
        Task { await refreshFamilyMessages() }
    }

    func refreshFamilyMessages() async {
        if haState.isAdmin {
            await ha.ingestRelayedFamilyMessages()
        }
        _ = await ha.loadFamilyMessages()
    }

    func markFamilyThreadRead(_ threadKey: String, at ts: Int64) {
        let cur = familyReadByThread[threadKey] ?? 0
        guard ts > cur else { return }
        familyReadByThread[threadKey] = ts
        if let data = try? JSONEncoder().encode(familyReadByThread),
           let str = String(data: data, encoding: .utf8) {
            defaults.set(str, forKey: Self.familyReadsKey)
        }
    }

    @discardableResult
    func sendFamilyMessage(to recipientId: String, recipientName: String, text: String) async throws -> FamilyMessage {
        try await ha.sendFamilyMessage(
            senderPersonId: familySenderId,
            senderName: familySenderName,
            senderDeviceId: intercomAudio.deviceId,
            recipientPersonId: recipientId,
            recipientName: recipientName,
            text: text
        )
    }

    @discardableResult
    func sendFamilyVoiceMessage(to recipientId: String, recipientName: String, clip: RecordedVoiceClip) async throws -> FamilyMessage {
        try await ha.sendFamilyVoiceMessage(
            senderPersonId: familySenderId,
            senderName: familySenderName,
            senderDeviceId: intercomAudio.deviceId,
            recipientPersonId: recipientId,
            recipientName: recipientName,
            audioBytes: clip.data,
            durationSec: clip.durationSec,
            waveform: clip.waveform
        )
    }

    func playFamilyVoiceNote(_ msg: FamilyMessage, withChime: Bool = false) async {
        if intercomAudio.activePlaybackKey == msg.id {
            intercomAudio.stopPlayback()
            return
        }
        if !msg.audioMediaId.isEmpty,
           let resolved = await ha.resolveTrustedIntercomMediaURL(mediaContentId: msg.audioMediaId),
           let url = URL(string: resolved) {
            intercomAudio.playURL(url, key: msg.id, withChime: withChime)
        } else if !msg.audioBase64.isEmpty {
            intercomAudio.playBase64(msg.audioBase64, key: msg.id, withChime: withChime)
        }
    }

    func dismissIncomingFamilyMessage() {
        incomingFamilyMsgTask?.cancel()
        incomingFamilyMsgTask = nil
        activeIncomingFamilyMessage = nil
    }

    private func observeIncomingFamilyMessages(_ messages: [FamilyMessage]) {
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        let devId = intercomAudio.deviceId
        let selfId = familySenderId
        for msg in messages {
            guard seenFamilyMsgIds.insert(msg.id).inserted else { continue }
            guard msg.ts >= familySessionStartMs - 15_000 else { continue }
            guard FamilyMessaging.isAddressedToDevice(msg, selfId: selfId, thisDeviceId: devId, isTabletMode: isPad) else { continue }
            if (familyReadByThread[msg.threadKey] ?? 0) >= msg.ts { continue }
            activeIncomingFamilyMessage = msg
            if isPad {
                showAmbientMode = false
            }
            incomingFamilyMsgTask?.cancel()
            incomingFamilyMsgTask = Task { [weak self] in
                try? await Task.sleep(for: .seconds(14))
                guard !Task.isCancelled else { return }
                self?.activeIncomingFamilyMessage = nil
            }
        }
    }

    var unitPrefs: ResolvedUnitPrefs {
        ResolvedUnitPrefs.resolve(config: config, haUnitSystem: haState.homeUnitSystem)
    }

    // MARK: - Per-User Access Control & Derived Cache Rebuild

    private func rebuildDerivedCaches() {
        let entities = haState.entities
        let policy = UserAccessControl.resolveActivePolicy(
            userId: haState.currentUser?.id,
            userName: haState.currentUser?.name,
            isAdmin: haState.isAdmin,
            policies: config.entities.userAccessPolicies
        )
        if activeAccessPolicy != policy { activeAccessPolicy = policy }

        let uid = haState.currentUser?.id ?? ""
        let uname = haState.currentUser?.name ?? ""
        let people = EntityResolver.people(entities: entities)
        let resolvedPersonId: String?
        if !uid.isEmpty, let byId = people.first(where: { $0.str("user_id") == uid }) {
            resolvedPersonId = byId.id
        } else if !uname.isEmpty, let byName = people.first(where: { $0.name.caseInsensitiveCompare(uname) == .orderedSame }) {
            resolvedPersonId = byName.id
        } else {
            resolvedPersonId = nil
        }
        if selfPersonId != resolvedPersonId { selfPersonId = resolvedPersonId }

        let resolvedRole = UserAccessControl.resolvePersonRole(
            personId: resolvedPersonId,
            labelsOf: haState.labelsOf,
            entities: entities
        )
        if selfPersonRole != resolvedRole { selfPersonRole = resolvedRole }

        let areas = UserAccessControl.filterAreas(haState.areas, policy: policy)
        if visibleAreas != areas { visibleAreas = areas }

        let baseVisible = DomainHelpers.visibleEntities(
            entities,
            hiddenIds: haState.hiddenIds,
            excludedIds: Set(config.entities.excludedEntities)
        )
        let visible = UserAccessControl.filterEntities(baseVisible, areaOf: haState.areaOf, policy: policy)
        if visibleEntities != visible { visibleEntities = visible }

        let nextAreaSummaries = DomainHelpers.areaSummaries(
            config: config,
            entities: visible,
            areas: areas,
            areaOf: haState.areaOf
        )
        if areaSummaries != nextAreaSummaries { areaSummaries = nextAreaSummaries }

        let nextLightRooms = DomainHelpers.lightRooms(
            entities: visible,
            areas: areas,
            areaOf: haState.areaOf
        )
        if lightRooms != nextLightRooms { lightRooms = nextLightRooms }

        var lights: [Entity] = []
        var climates: [Entity] = []
        var covers: [Entity] = []
        var activeVacuums = 0
        var unlockedLocks = 0
        for e in visible.values {
            switch e.domain {
            case "light":
                if e.attrs["entity_id"] == nil && e.state != "unavailable" {
                    lights.append(e)
                }
            case "climate":
                if !EntityResolver.isEvEntity(config: config, entityId: e.id) && e.id != config.entities.poolHeater {
                    climates.append(e)
                }
            case "cover":
                if !EntityResolver.isEvEntity(config: config, entityId: e.id) && e.state != "unavailable" {
                    covers.append(e)
                }
            case "vacuum":
                if e.state == "cleaning" || e.state == "returning" { activeVacuums += 1 }
            case "lock":
                if !EntityResolver.isEvEntity(config: config, entityId: e.id) && e.state != "locked" { unlockedLocks += 1 }
            default:
                break
            }
        }
        lights.sort { $0.name.lowercased() < $1.name.lowercased() }
        climates.sort { $0.name.lowercased() < $1.name.lowercased() }
        covers.sort { $0.name.lowercased() < $1.name.lowercased() }

        if allIndividualLights != lights { allIndividualLights = lights }
        let nextLightsOn = lights.filter(\.isOn).count
        if lightsOnCount != nextLightsOn { lightsOnCount = nextLightsOn }
        if houseClimates != climates { houseClimates = climates }
        if houseCovers != covers { houseCovers = covers }

        let curUnitPrefs = unitPrefs
        let nextMould = ClimateIntelligence.assessRoomMouldRisks(
            config: config,
            entities: visible,
            areas: areas,
            areaOf: haState.areaOf,
            unitPrefs: curUnitPrefs
        )
        if mouldRisks != nextMould { mouldRisks = nextMould }

        let nextTariffAdvice = ClimateIntelligence.evaluateTariffClimateAdvice(
            config: config,
            entities: visible,
            overrides: config.entities.climateOverrides,
            timeZone: haState.homeTimeZone,
            unitPrefs: unitPrefs
        )
        if tariffClimateAdvice != nextTariffAdvice { tariffClimateAdvice = nextTariffAdvice }

        var badges: [ConsoleTab: Int] = [:]
        let openCovers = covers.filter { $0.state == "open" || $0.state == "opening" }.count
        let roomsBadge = nextLightsOn + openCovers
        if roomsBadge > 0 { badges[.areas] = roomsBadge }
        let activeClimates = climates.filter { $0.available && $0.state != "off" }.count
        if activeClimates > 0 { badges[.climate] = activeClimates }

        let evList = VehicleDiscovery.discover(config: config, entities: visible, haDefaultIsF: haState.homeUnitSystem.isFahrenheit)
        let evAttention = evList.filter { $0.isCharging || $0.motionState == .driving }.count
        if evAttention > 0 { badges[.energy] = evAttention }

        let unreadFamily = totalUnreadFamilyMessages
        if unreadFamily > 0 { badges[.family] = unreadFamily }

        let netSnap = NetworkDiscovery.discover(entities: visible)
        let offlineNet = netSnap.nodes.filter { !$0.online }.count + (netSnap.internetOk == false ? 1 : 0)
        let openPerimeter = SecurityClassifier.selectPerimeterSensors(
            entities: visible,
            labelsOf: haState.labelsOf,
            config: config
        ).sensors.filter { $0.isOn || $0.state == "open" || $0.state == "opening" }.count
        let securityAttention = unlockedLocks + openPerimeter + offlineNet
        if securityAttention > 0 { badges[.security] = securityAttention }

        let playingMedia = MediaHelpers.discoverMediaDevices(
            config: config,
            entities: visible,
            deviceOf: haState.deviceOf
        ).filter { visible[$0.id]?.state == "playing" }.count
        let activeCoffee = config.entities.coffeeSwitch.nilIfBlank.flatMap { entities[$0]?.isOn } == true ? 1 : 0
        let activeManage = activeVacuums + activeCoffee + playingMedia + DomainHelpers.activeApplianceCycles(config: config, entities: entities).count
        if activeManage > 0 { badges[.devices] = activeManage }

        if tabBadges != badges { tabBadges = badges }

        // Auto-open live doorbell video call when a doorbell chime/ring sensor fires
        let chimeNow = EntityResolver.doorbellChimeState(config: config, entities: entities)
        if !doorbellChimeHydrated {
            if !entities.isEmpty {
                lastDoorbellChimeState = chimeNow
                doorbellChimeHydrated = true
            }
        } else if let chimeNow, chimeNow != lastDoorbellChimeState {
            lastDoorbellChimeState = chimeNow
            let cam = EntityResolver.doorbellCamera(config: config, entities: entities)
            let isPad = UIDevice.current.userInterfaceIdiom == .pad
            let canShow = EntityResolver.shouldShowDoorbellPopup(
                config: config,
                isTabletMode: isPad,
                hasDoorbellCamera: cam != nil,
                isRestricted: isRestrictedSession
            )
            if canShow, let cam {
                openDoorbellCall(camera: cam, ringing: true)
            }
        }
    }

    func openDoorbellCall(camera: Entity, ringing: Bool) {
        open3DHouse = false
        showAmbientMode = false
        doorbellCallIsRinging = ringing
        activeDoorbellCallCamera = camera
        if ringing && !isRestrictedSession && !forcedKidMode {
            let replies = config.entities.doorbellQuickReplies.isEmpty
                ? ["Just a moment — coming now!", "Please leave it at the door, thanks!"]
                : config.entities.doorbellQuickReplies
            let porchId = EntityResolver.doorbellLight(config: config, entities: haState.entities)?.id ?? ""
            watchBridge.pushDoorbellAlert(cameraName: camera.name, quickReplies: replies, porchLightId: porchId)
        }
    }

    func hangUpDoorbellCall() {
        intercomAudio.cancelRecording()
        if let cam = activeDoorbellCallCamera {
            CameraStreamPool.shared.invalidate(cam.id)
        }
        doorbellCallIsRinging = false
        activeDoorbellCallCamera = nil
    }

    func triggerTestDoorbellCall() {
        guard let cam = EntityResolver.doorbellCamera(config: config, entities: haState.entities) else {
            showToast("No doorbell camera configured yet")
            return
        }
        showSettings = false
        openDoorbellCall(camera: cam, ringing: true)
    }

    var shouldPlayDoorbellRingSound: Bool {
        guard config.entities.doorbellRingSound else { return false }
        let hour = homeCalendar.component(.hour, from: Date())
        let quietHour = hour >= 22 || hour < 7
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let napActive = LifeEventModesEngine.activeModes(config: config, nowMs: nowMs)
            .contains { $0.kind == LifeEventModesEngine.kindNap }
        return !(config.entities.whisperNightMode && (quietHour || napActive))
    }

    func sendDoorbellTextReply(_ text: String) async {
        let clean = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        let entities = haState.entities
        if let scriptId = EntityResolver.doorbellReplyScript(config: config, entities: entities) {
            try? await ha.callService(
                domain: "script",
                service: "turn_on",
                entityId: scriptId,
                data: ["variables": .object(["message": .string(clean)])]
            )
        } else if let speaker = EntityResolver.doorbellSpeaker(config: config, entities: entities) {
            let tts = EntityResolver.primaryTtsEntity(entities: entities)?.id
            try? await ha.speakTts(speakerIds: [speaker.id], message: clean, ttsEntityId: tts)
        } else if let broadcast = EntityResolver.broadcastScript(config: config, entities: entities) {
            try? await ha.callService(
                domain: "script",
                service: "turn_on",
                entityId: broadcast,
                data: ["variables": .object(["message": .string(clean)])]
            )
        }
        showToast("Sent: \"\(clean)\"")
    }

    func sendDoorbellVoiceReply(clip: RecordedVoiceClip) async {
        let entities = haState.entities
        do {
            let fileName = "doorbell_reply_\(Int64(Date().timeIntervalSince1970 * 1000)).\(clip.fileExtension)"
            let mediaId = try await ha.uploadLocalMedia(fileName: fileName, bytes: clip.data, mimeType: clip.mimeType)
            if let speaker = EntityResolver.doorbellSpeaker(config: config, entities: entities) {
                try await ha.playMediaAnnounce(speakerIds: [speaker.id], mediaContentId: mediaId, mimeType: clip.mimeType)
            } else {
                let speakers = EntityResolver.intercomSpeakers(
                    config: config,
                    entities: visibleEntities,
                    platformOf: haState.platformOf,
                    deviceOf: haState.deviceOf,
                    areaOf: haState.areaOf
                ).map(\.id)
                if !speakers.isEmpty {
                    try await ha.playMediaAnnounce(speakerIds: speakers, mediaContentId: mediaId, mimeType: clip.mimeType)
                }
            }
            showToast("Voice reply sent")
        } catch {
            showToast("Voice reply failed: \(error.localizedDescription)")
        }
    }

    var forcedKidMode: Bool {
        !haState.isAdmin && UserAccessControl.isForcedKidMode(selfPersonRole)
    }

    var isRestrictedSession: Bool {
        activeAccessPolicy != nil || forcedKidMode
    }

    var allowedSubViews: Set<String> {
        UserAccessControl.allowedSubViews(policy: activeAccessPolicy)
    }

    var allowedTabs: [ConsoleTab] {
        guard let policy = activeAccessPolicy, !policy.allowedTabs.isEmpty || !policy.allowedSubViews.isEmpty else {
            return tabOrder
        }
        let spaces = UserAccessControl.allowedSpaces(policy: policy)
        let filtered = tabOrder.filter { spaces.contains($0.rawValue) }
        return filtered.isEmpty ? [.overview] : filtered
    }

    func navigateToSpaceKey(_ rawKey: String, areaId: String? = nil) {
        guard let spaceRaw = SpaceMigration.migrateTabKey(rawKey),
              let dest = ConsoleTab(rawValue: spaceRaw),
              allowedTabs.contains(dest) else { return }
        if let sub = SpaceMigration.defaultSubViewForKey(rawKey) {
            guard allowedSubViews.contains(sub) else { return }
            switch sub {
            case SpaceMigration.subviewRooms, SpaceMigration.subviewLights, SpaceMigration.subviewCovers:
                roomsSubView = sub
            case SpaceMigration.subviewFamily, SpaceMigration.subviewCalendar:
                familySubView = sub
            case SpaceMigration.subviewSecurity, SpaceMigration.subviewHomeToday, SpaceMigration.subviewNetwork:
                securitySubView = sub
            case SpaceMigration.subviewClimate, SpaceMigration.subviewWeather:
                climateSubView = sub
            case SpaceMigration.subviewEnergy, SpaceMigration.subviewCars:
                energySubView = sub
            case SpaceMigration.subviewDevices, SpaceMigration.subviewMedia, SpaceMigration.subviewFlows:
                manageSubView = sub
            default:
                break
            }
        }
        focusedAreaId = areaId
        activeTab = dest
    }

    var canUse3D: Bool { false }

    var homeName: String {
        EntityResolver.homeName(config: config, entities: haState.entities)
    }

    var currentWeather: Entity? {
        EntityResolver.weather(config: config, entities: haState.entities)
    }

    var currentWeatherCondition: String? {
        EntityResolver.currentWeatherCondition(config: config, entities: haState.entities)
    }

    var currentWeatherTemp: Double? {
        EntityResolver.currentWeatherTemp(config: config, entities: haState.entities)
    }

    var currentWeatherTempC: Double? {
        EntityResolver.currentWeatherTempC(
            config: config,
            entities: haState.entities,
            haIsFahrenheit: haState.homeUnitSystem.isFahrenheit
        )
    }

    var indoorAverageTempC: Double? {
        let haF = haState.homeUnitSystem.isFahrenheit
        let temps = houseClimates
            .filter { !ClimateIntelligence.isWaterOrPoolClimate($0, config: config) }
            .compactMap { c -> Double? in
                guard let raw = c.double("current_temperature") else { return nil }
                let unit = c.str("temperature_unit") ?? c.str("unit_of_measurement")
                return HouseUnits.tempToC(
                    raw,
                    entityUnit: unit,
                    haDefaultIsF: ClimateIntelligence.climateEntityIsFahrenheit(c, haDefaultIsF: haF)
                )
            }
            .filter { (5.0...45.0).contains($0) }
        guard !temps.isEmpty else { return nil }
        return temps.reduce(0, +) / Double(temps.count)
    }

    var indoorAverageTemp: Double? {
        indoorAverageTempC.map { HouseUnits.cToDisplay($0, isFahrenheit: unitPrefs.isFahrenheit) }
    }

    var activeApplianceCycles: [DomainHelpers.ApplianceCycle] {
        DomainHelpers.activeApplianceCycles(config: config, entities: haState.entities)
    }

    // MARK: - Sort Preferences

    func sortMode(for tabKey: String) -> TabSortMode {
        tabSortModes[tabKey] ?? .recent
    }

    func toggleSortMode(for tabKey: String) {
        let next = sortMode(for: tabKey).next()
        tabSortModes[tabKey] = next
    }

    func moveTab(from source: IndexSet, to destination: Int) {
        tabOrder.move(fromOffsets: source, toOffset: destination)
    }

    func resetTabOrder() {
        tabOrder = ConsoleTab.defaultOrder
    }

    var visibleOverviewCards: [OverviewCardId] {
        OverviewCardId.visibleOrder(order: overviewOrder, hidden: hiddenOverviewCards)
    }

    func moveOverviewCard(from source: IndexSet, to destination: Int) {
        overviewOrder.move(fromOffsets: source, toOffset: destination)
    }

    func setOverviewCardVisible(_ card: OverviewCardId, visible: Bool) {
        if visible {
            hiddenOverviewCards.remove(card)
        } else {
            hiddenOverviewCards.insert(card)
        }
    }

    func resetOverviewLayout() {
        overviewOrder = OverviewCardId.defaultOrder
        hiddenOverviewCards = []
    }

    // MARK: - Observers

    private func startObservers() {
        networkObserver.start { [endpoints, ha, auth, configStore] available in
            Task {
                await endpoints.reset()
                if available {
                    let isSignedIn = await auth.signedIn
                    if isSignedIn && configStore.current.hasHaUrl {
                        await ha.reconnect()
                    }
                }
            }
        }

        configTask = Task { [weak self] in
            guard let self else { return }
            for await cfg in configStore.updates() {
                self.config = cfg
            }
        }

        stateTask = Task { [weak self] in
            guard let self else { return }
            self.homePlan = await self.planRepo.localPlan()

            self.signedIn = await auth.signedIn
            if self.signedIn && self.config.setupComplete && self.config.hasHaUrl {
                await ha.start()
            }
            for await snap in await ha.stateUpdates() {
                self.haState = snap
                self.observeIncomingFamilyMessages(snap.familyMessages)
                if self.recencyStore.observeEntities(snap.entities) {
                    self.recencyTouches = self.recencyStore.touches
                }
                if let shared = snap.remoteSharedConfig {
                    _ = self.configStore.applySharedConfig(shared)
                }
                let accessUid = snap.currentUser?.id
                let accessAdmin = snap.isAdmin
                let accessPolicies = self.config.entities.userAccessPolicies
                let accessRole = self.selfPersonRole
                if self.lastAccessUserId != accessUid ||
                    self.lastAccessIsAdmin != accessAdmin ||
                    self.lastAccessRole != accessRole ||
                    self.lastAccessPolicies != accessPolicies {
                    self.lastAccessUserId = accessUid
                    self.lastAccessIsAdmin = accessAdmin
                    self.lastAccessRole = accessRole
                    self.lastAccessPolicies = accessPolicies
                    await self.ha.updateAccessContext(
                        policies: accessPolicies,
                        personRole: accessRole
                    )
                }
                if !self.allowedTabs.contains(self.activeTab), let first = self.allowedTabs.first {
                    self.activeTab = first
                }
                if let focused = self.focusedAreaId,
                   !UserAccessControl.isAreaAllowed(focused, policy: self.activeAccessPolicy) {
                    self.focusedAreaId = nil
                }
                if self.open3DHouse && !self.canUse3D {
                    self.open3DHouse = false
                }
                self.syncWidgetSnapshot(forceReload: false)
                if snap.link == .online {
                    let resolvedUrl = await self.endpoints.ha()
                    if self.activeEndpointLabel != resolvedUrl {
                        self.activeEndpointLabel = resolvedUrl
                    }
                    if !self.recencyHistoryFetched && !snap.entities.isEmpty {
                        self.recencyHistoryFetched = true
                        Task { [weak self] in
                            await self?.refreshRecencyHistory()
                        }
                    }
                    if !self.threeDBootstrapped && self.canUse3D {
                        self.threeDBootstrapped = true
                        Task { [weak self] in
                            await self?.refresh3DAssets()
                        }
                    }
                }
            }
        }

        intercomTask = Task { [weak self] in
            guard let self else { return }
            for await ev in await ha.intercomEvents() {
                self.recentIntercoms.insert(ev, at: 0)
                if self.recentIntercoms.count > 25 {
                    self.recentIntercoms = Array(self.recentIntercoms.prefix(25))
                }
                if ev.senderId != self.intercomAudio.deviceId {
                    self.showIncomingIntercomBanner(ev)
                    await self.intercomAudio.playIncoming(event: ev, ha: self.ha)
                }
            }
        }

        habitTask = Task { [weak self] in
            guard let self else { return }
            for await callEv in await ha.serviceCallEvents() {
                self.habitTracker.record(event: callEv)
                self.habitSuggestions = self.habitTracker.suggestions()
            }
        }
    }

    private func refreshRecencyHistory() async {
        let ids = visibleEntities.values
            .filter { ["climate", "cover", "vacuum"].contains($0.domain) }
            .map(\.id)
        guard !ids.isEmpty else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let startMs = nowMs - (7 * 24 * 60 * 60 * 1000)
        if let history = try? await ha.history(ids: ids, startMs: startMs, endMs: nowMs) {
            recencyStore.updateFromHistory(queriedIds: ids, history: history)
            recencyHistoryTimes = recencyStore.historyTimes
        }
    }

    // MARK: - Auth & Setup

    func saveLongLivedLogin(
        haLocalUrl: String,
        haRemoteUrl: String,
        homeName: String,
        token: String,
        markSetupComplete: Bool = true
    ) async {
        configStore.update { cfg in
            if !homeName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                cfg.homeName = homeName.trimmingCharacters(in: .whitespacesAndNewlines)
            }
            cfg.haLocalUrl = AppConfig.normalizeUrl(haLocalUrl)
            cfg.haRemoteUrl = AppConfig.normalizeUrl(haRemoteUrl)
            cfg.authMode = AppConfig.authToken
            if markSetupComplete {
                cfg.setupComplete = true
            }
        }
        await auth.saveLongLivedToken(token)
        authError = nil
        signedIn = true
        await endpoints.reset()
        await ha.start()
        await ha.reconnect()
        await syncToAppleWatch(force: true)
    }

    func startOAuthSignIn(
        haLocalUrl: String,
        haRemoteUrl: String,
        homeName: String,
        oauthClientId: String
    ) async -> Bool {
        configStore.update { cfg in
            if !homeName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                cfg.homeName = homeName.trimmingCharacters(in: .whitespacesAndNewlines)
            }
            cfg.haLocalUrl = AppConfig.normalizeUrl(haLocalUrl)
            cfg.haRemoteUrl = AppConfig.normalizeUrl(haRemoteUrl)
            cfg.authMode = AppConfig.authOAuth
            cfg.oauthClientId = oauthClientId.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        authError = nil
        do {
            let loginURL = try await auth.loginURL()
            let callbackURL = try await oauthCoordinator.signIn(url: loginURL, callbackScheme: Self.authScheme)
            await auth.finish(callbackURL: callbackURL)
            let nowSignedIn = await auth.signedIn
            signedIn = nowSignedIn
            authError = await auth.lastError
            if nowSignedIn {
                await endpoints.reset()
                await ha.start()
                await ha.reconnect()
                await syncToAppleWatch(force: true)
            }
            return nowSignedIn
        } catch {
            authError = error.localizedDescription
            return false
        }
    }

    func finishSetupWizard(with draft: AppConfig) async {
        let prevLocal = config.haLocalUrl
        let prevRemote = config.haRemoteUrl
        var finalConfig = draft
        finalConfig.haLocalUrl = AppConfig.normalizeUrl(draft.haLocalUrl, defaultHttps: false)
        finalConfig.haRemoteUrl = AppConfig.normalizeUrl(draft.haRemoteUrl, defaultHttps: true)
        finalConfig.houseLocalUrl = AppConfig.normalizeUrl(draft.houseLocalUrl, defaultHttps: false)
        finalConfig.houseRemoteUrl = AppConfig.normalizeUrl(draft.houseRemoteUrl, defaultHttps: true)
        finalConfig.otaUrl = AppConfig.normalizeUrl(draft.otaUrl, defaultHttps: true)
        finalConfig.setupComplete = true
        let haOriginChanged = (!prevLocal.isEmpty && prevLocal != finalConfig.haLocalUrl)
            || (!prevRemote.isEmpty && prevRemote != finalConfig.haRemoteUrl)
        if haOriginChanged {
            watchBridge.clearWatchCredentials()
            await ha.stop()
            await auth.signOut()
            signedIn = false
        }
        configStore.save(finalConfig)
        showSetupWizard = false
        await endpoints.reset()
        let isSignedIn = await auth.signedIn
        signedIn = isSignedIn
        if isSignedIn && finalConfig.hasHaUrl {
            await ha.start()
            await ha.reconnect()
            await syncToAppleWatch(force: true)
        }
    }

    func openSetup(step: Int = 0) {
        guard haState.isAdmin || !signedIn || !config.setupComplete else {
            showToast("Admin permissions required to edit server setup")
            return
        }
        setupInitialStep = step
        showSettings = false
        showSetupWizard = true
    }

    func signOut() async {
        CameraStreamPool.shared.releaseAll()
        watchBridge.clearWatchCredentials()
        await ha.clearAllLocalData()
        await auth.signOut()
        configStore.clearHouseholdDataOnSignOut()
        widgetSnapshotStore.clear()
        WidgetCenter.shared.reloadAllTimelines()
        let dataStore = WKWebsiteDataStore.default()
        let types = WKWebsiteDataStore.allWebsiteDataTypes()
        await dataStore.removeData(ofTypes: types, modifiedSince: .distantPast)
        let appSupportDir = FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)
            .first ?? FileManager.default.temporaryDirectory
        try? FileManager.default.removeItem(at: appSupportDir.appendingPathComponent("home-plan.json"))
        try? FileManager.default.removeItem(at: appSupportDir.appendingPathComponent("3d-models", isDirectory: true))
        try? FileManager.default.removeItem(at: appSupportDir.appendingPathComponent("ha-cache.json"))
        signedIn = false
        recencyHistoryFetched = false
        threeDBootstrapped = false
        recentIntercoms = []
        activeIncomingIntercom = nil
        open3DHouse = false
        showSettings = false
        focusedAreaId = nil
    }

    // MARK: - Optional Room Plan Sync

    func refresh3DAssets(force: Bool = false) async {
        guard !isRefreshing3D else { return }
        guard config.hasHouseServer else {
            modelError = nil
            return
        }
        isRefreshing3D = true
        modelError = nil
        if force {
            await endpoints.reset()
        }

        // 1. Refresh architectural boot plan (room footprints, lamp links, lat/lon)
        do {
            if let plan = try await planRepo.refresh() {
                homePlan = plan
            } else if homePlan == nil {
                homePlan = await planRepo.localPlan()
            }
        } catch {
            if homePlan == nil {
                homePlan = await planRepo.localPlan()
            }
        }

        isRefreshing3D = false
    }

    // MARK: - Deep Links

    func handleDeepLink(_ url: URL) async {
        let host = url.host?.lowercased() ?? ""
        switch host {
        case "auth":
            await auth.finish(callbackURL: url)
            signedIn = await auth.signedIn
            authError = await auth.lastError
            if signedIn && config.hasHaUrl {
                await ha.start()
                await ha.reconnect()
            }
        case "room":
            let areaId = url.pathComponents.dropFirst().first
            if let areaId, UserAccessControl.isAreaAllowed(areaId, policy: activeAccessPolicy),
               allowedTabs.contains(.areas) {
                focusedAreaId = areaId
                activeTab = .areas
            }
        case "house":
            if canUse3D {
                open3DHouse = true
                if allowedTabs.contains(.areas) { activeTab = .areas }
            }
        case "console":
            if let seg = url.pathComponents.dropFirst().first?.lowercased() {
                navigateToSpaceKey(seg)
            }
        default:
            break
        }
    }

    // MARK: - Shared Config Sync & Auto-Detect

    func pullSharedConfig() async -> Result<Bool, Error> {
        do {
            guard let shared = try await ha.loadSharedConfig() else {
                return .success(false)
            }
            let applied = configStore.applySharedConfig(shared, force: true)
            return .success(applied)
        } catch {
            return .failure(error)
        }
    }

    func pushSharedConfig() async -> Result<Void, Error> {
        let shared = configStore.current.toSharedHomeConfig()
        do {
            try await ha.saveSharedConfig(shared)
            configStore.markConfigSynced(updatedAt: shared.updatedAt)
            return .success(())
        } catch {
            return .failure(error)
        }
    }

    func runAutoDetect() -> Int {
        let detected = EntityAutoDetector.detect(current: config.entities, entities: haState.entities)
        if detected.filledCount > 0 {
            configStore.update { cfg in
                cfg.entities = detected.config
            }
            showToast("Auto-detected \(detected.filledCount) entity mappings")
        } else {
            showToast("All detectable entities are already mapped")
        }
        return detected.filledCount
    }

    // MARK: - Undo & Toast Helpers

    func showToast(_ message: String) {
        toastTask?.cancel()
        toastMessage = message
        toastTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            guard !Task.isCancelled else { return }
            self?.toastMessage = nil
        }
    }

    func offerUndo(label: String, restoreCalls: [ServiceCallSpec]) {
        guard !restoreCalls.isEmpty else { return }
        undoTask?.cancel()
        let action = UndoAction(
            label: label,
            restoreCalls: restoreCalls,
            expiresAt: Date().addingTimeInterval(6.0)
        )
        undoAction = action
        undoTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 6_000_000_000)
            guard !Task.isCancelled else { return }
            if self?.undoAction?.id == action.id {
                self?.undoAction = nil
            }
        }
    }

    func triggerUndo() {
        guard let pending = undoAction else { return }
        undoTask?.cancel()
        undoAction = nil
        Task {
            await ha.executeServiceCalls(pending.restoreCalls, recordHabit: false)
            showToast("Reverted \(pending.label)")
        }
    }

    func dismissUndo() {
        undoTask?.cancel()
        undoAction = nil
    }

    private func recordTouch(_ entityId: String) {
        recencyStore.record(entityId)
        recencyTouches = recencyStore.touches
    }

    // MARK: - Entity Controls

    func toggleEntity(_ entity: Entity) {
        guard entity.available else { return }
        Haptics.light()
        recordTouch(entity.id)
        Task {
            switch entity.domain {
            case "light", "switch", "fan", "input_boolean":
                let svc = entity.isOn ? "turn_off" : "turn_on"
                try? await ha.callService(domain: entity.domain, service: svc, entityId: entity.id)
            case "lock":
                let svc = entity.state == "locked" ? "unlock" : "lock"
                try? await ha.callService(domain: "lock", service: svc, entityId: entity.id)
            case "cover":
                let isOpen = entity.state == "open" || entity.state == "opening"
                let svc = isOpen ? "close_cover" : "open_cover"
                try? await ha.callService(domain: "cover", service: svc, entityId: entity.id)
            case "scene", "script":
                try? await ha.callService(domain: entity.domain, service: "turn_on", entityId: entity.id)
            case "button", "input_button":
                try? await ha.callService(domain: entity.domain, service: "press", entityId: entity.id)
            case "climate":
                let svc = entity.state == "off" ? "turn_on" : "turn_off"
                try? await ha.callService(domain: "climate", service: svc, entityId: entity.id)
            default:
                break
            }
        }
    }

    func setLightBrightness(_ entity: Entity, pct: Int) {
        let clamped = min(max(pct, 1), 100)
        recordTouch(entity.id)
        Task {
            try? await ha.callService(
                domain: "light",
                service: "turn_on",
                entityId: entity.id,
                data: ["brightness_pct": .int(Int64(clamped))]
            )
        }
    }

    func setLightData(_ entity: Entity, data: JSONObject) {
        Haptics.light()
        recordTouch(entity.id)
        Task {
            try? await ha.callService(
                domain: "light",
                service: "turn_on",
                entityId: entity.id,
                data: data
            )
        }
    }

    func sendLightCall(service: String, lights: [Entity], data: JSONObject = [:], transitionSec: Int = 0) {
        let targets = lights.filter(\.available)
        guard !targets.isEmpty else { return }
        Haptics.light()
        let ids = targets.map(\.id)
        for id in ids { recordTouch(id) }
        let payload = LightDynamics.withTransition(data, transitionSec: transitionSec)
        Task {
            try? await ha.callService(domain: "light", service: service, entityIds: ids, data: payload)
        }
    }

    func setRoomLights(roomName: String, lightIds: [String], turnOn: Bool) {
        guard !lightIds.isEmpty else { return }
        Haptics.medium()
        let current = lightIds.compactMap { haState.entities[$0] }
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(current))
        for id in lightIds { recordTouch(id) }
        Task {
            try? await ha.callService(
                domain: "light",
                service: turnOn ? "turn_on" : "turn_off",
                entityIds: lightIds
            )
        }
        if !turnOn && current.contains(where: \.isOn) {
            offerUndo(label: "\(roomName) lights off", restoreCalls: restore)
        }
    }

    func turnOffAllLights() {
        let onLights = allIndividualLights.filter(\.isOn)
        guard !onLights.isEmpty else { return }
        Haptics.medium()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(onLights))
        let ids = onLights.map(\.id)
        Task {
            try? await ha.callService(domain: "light", service: "turn_off", entityIds: ids)
        }
        offerUndo(label: "\(ids.count) lights off", restoreCalls: restore)
    }

    func setGroupLightsBrightness(label: String, lights: [Entity], pct: Int) {
        let targets = DomainHelpers.lightGroupBrightnessTargets(lights)
        guard !targets.isEmpty else { return }
        let clamped = min(max(pct, 1), 100)
        Haptics.light()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(targets))
        let ids = targets.map(\.id)
        for id in ids { recordTouch(id) }
        Task {
            try? await ha.callService(
                domain: "light",
                service: "turn_on",
                entityIds: ids,
                data: ["brightness_pct": .int(Int64(clamped))]
            )
        }
        offerUndo(label: "\(label): \(clamped)%", restoreCalls: restore)
    }

    func applyLightScenePreset(
        label: String,
        lights: [Entity],
        preset: DomainHelpers.LightScenePresetSpec,
        preferLitOnly: Bool
    ) {
        let targets = DomainHelpers.lightGroupPresetTargets(lights, preferLitOnly: preferLitOnly)
        guard !targets.isEmpty else { return }
        var grouped: [String: ([String], JSONObject)] = [:]
        var affected: [Entity] = []
        for l in targets {
            guard let payload = DomainHelpers.lightPresetPayload(for: l, preset: preset) else { continue }
            affected.append(l)
            let key = payload.keys.sorted().map { "\($0)=\(payload[$0]!)" }.joined(separator: ";")
            if var existing = grouped[key] {
                existing.0.append(l.id)
                grouped[key] = existing
            } else {
                grouped[key] = ([l.id], payload)
            }
        }
        guard !affected.isEmpty else { return }
        Haptics.medium()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(affected))
        for l in affected { recordTouch(l.id) }
        let batches = Array(grouped.values)
        Task {
            for (ids, payload) in batches {
                try? await ha.callService(domain: "light", service: "turn_on", entityIds: ids, data: payload)
            }
        }
        offerUndo(label: "\(label) · \(preset.label)", restoreCalls: restore)
    }

    func setGroupLightsKelvin(label: String, lights: [Entity], kelvin: Int) {
        let targets = DomainHelpers.lightGroupPresetTargets(lights, preferLitOnly: true)
            .filter { DomainHelpers.lightSupportsColorTemp($0) }
        guard !targets.isEmpty else { return }
        Haptics.light()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(targets))
        var byKelvin: [Int: [String]] = [:]
        for l in targets {
            recordTouch(l.id)
            let minK = l.int("min_color_temp_kelvin") ?? 2200
            let maxK = max(l.int("max_color_temp_kelvin") ?? 6500, minK)
            let clamped = min(max(kelvin, minK), maxK)
            byKelvin[clamped, default: []].append(l.id)
        }
        let batches = byKelvin
        Task {
            for (k, ids) in batches {
                try? await ha.callService(
                    domain: "light",
                    service: "turn_on",
                    entityIds: ids,
                    data: ["color_temp_kelvin": .int(Int64(k))]
                )
            }
        }
        offerUndo(label: "\(label) · \(kelvin)K", restoreCalls: restore)
    }

    func setGroupLightsRGB(label: String, lights: [Entity], rgb: [Int]) {
        let targets = DomainHelpers.lightGroupPresetTargets(lights, preferLitOnly: true)
            .filter { DomainHelpers.lightSupportsRGB($0) }
        guard !targets.isEmpty else { return }
        Haptics.light()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(targets))
        let ids = targets.map(\.id)
        for id in ids { recordTouch(id) }
        let payload: JSONObject = ["rgb_color": .array(rgb.map { .int(Int64($0)) })]
        Task {
            try? await ha.callService(domain: "light", service: "turn_on", entityIds: ids, data: payload)
        }
        offerUndo(label: "\(label) colour", restoreCalls: restore)
    }

    func activateHaScene(_ scene: Entity) {
        Haptics.medium()
        Task {
            try? await ha.callService(domain: "scene", service: "turn_on", entityId: scene.id)
        }
    }

    func setClimateMode(_ entity: Entity, mode: String) {
        Haptics.light()
        recordTouch(entity.id)
        if mode.caseInsensitiveCompare("off") == .orderedSame {
            clearClimateOverrideEntry(entity.id)
        }
        Task {
            try? await ha.callService(
                domain: "climate",
                service: "set_hvac_mode",
                entityId: entity.id,
                data: ["hvac_mode": .string(mode)]
            )
        }
    }

    func setClimateTemp(_ entity: Entity, temp: Double) {
        Haptics.selection()
        recordTouch(entity.id)
        let rounded = (temp * 2.0).rounded() / 2.0
        Task {
            try? await ha.callService(
                domain: "climate",
                service: "set_temperature",
                entityId: entity.id,
                data: ["temperature": .double(rounded)]
            )
        }
    }

    func setClimateFanMode(_ entity: Entity, fanMode: String) {
        Haptics.selection()
        recordTouch(entity.id)
        Task {
            try? await ha.callService(
                domain: "climate",
                service: "set_fan_mode",
                entityId: entity.id,
                data: ["fan_mode": .string(fanMode)]
            )
        }
    }

    func setClimatePreset(_ entity: Entity, preset: String) {
        Haptics.selection()
        recordTouch(entity.id)
        Task {
            try? await ha.callService(
                domain: "climate",
                service: "set_preset_mode",
                entityId: entity.id,
                data: ["preset_mode": .string(preset)]
            )
        }
    }

    func turnOffAllClimates() {
        let active = houseClimates.filter { $0.available && $0.state != "off" }
        guard !active.isEmpty else { return }
        Haptics.medium()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(active))
        let ids = active.map(\.id)
        let idSet = Set(ids)
        if config.entities.climateOverrides.contains(where: { idSet.contains($0.entityId) }) {
            updateEntityConfigAndSync { ec in
                ec.climateOverrides.removeAll { idSet.contains($0.entityId) }
            }
        }
        for id in ids { recordTouch(id) }
        Task {
            try? await ha.callService(
                domain: "climate",
                service: "set_hvac_mode",
                entityIds: ids,
                data: ["hvac_mode": .string("off")]
            )
        }
        offerUndo(label: "\(ids.count) climate zones off", restoreCalls: restore)
    }

    // MARK: - Climate Intelligence (Timed Overrides, Mould Risk, Tariff Advisor)

    var activeClimateOverrides: [ClimateOverride] {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        return ClimateIntelligence.activeOverrides(config.entities.climateOverrides, nowMs: nowMs)
    }

    func activeClimateOverride(for entityId: String) -> ClimateOverride? {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        return ClimateIntelligence.activeOverrideFor(entityId, in: config.entities.climateOverrides, nowMs: nowMs)
    }

    var useHaBrain: Bool { haState.haBrainActive && config.preferHaBrain }

    func setPreferHaBrain(_ enabled: Bool) {
        configStore.update { $0.preferHaBrain = enabled }
        config = configStore.current
    }

    private func updateEntityConfigAndSync(_ mutate: @escaping (inout EntityConfig) -> Void) {
        let prevPromises = configStore.current.entities.promises
        let prevThermostats = configStore.current.entities.renter.virtualThermostats
        configStore.update { cfg in
            mutate(&cfg.entities)
        }
        config = configStore.current
        if haState.isAdmin {
            let nextPromises = configStore.current.entities.promises
            let nextThermostats = configStore.current.entities.renter.virtualThermostats
            let shouldSyncBrain = useHaBrain && (nextPromises != prevPromises || nextThermostats != prevThermostats)
            Task { [weak self] in
                guard let self else { return }
                _ = await self.pushSharedConfig()
                if shouldSyncBrain {
                    await self.ha.syncHaBrainRules(promises: nextPromises, thermostats: nextThermostats)
                }
            }
        }
    }

    func saveEntityConfig(_ next: EntityConfig) {
        updateEntityConfigAndSync { ec in
            ec = next
        }
        config = configStore.current
    }

    func updateEntityConfig(_ mutate: @escaping (inout EntityConfig) -> Void) {
        updateEntityConfigAndSync(mutate)
        config = configStore.current
    }

    func setOtaUrl(_ rawUrl: String) {
        let normalized = AppConfig.normalizeUrl(rawUrl, defaultHttps: true)
        configStore.update { cur in
            cur.otaUrl = normalized
        }
        config = configStore.current
        if haState.isAdmin {
            Task { [weak self] in
                _ = await self?.pushSharedConfig()
            }
        }
    }

    private func clearClimateOverrideEntry(_ entityId: String) {
        guard config.entities.climateOverrides.contains(where: { $0.entityId == entityId }) else { return }
        updateEntityConfigAndSync { ec in
            ec.climateOverrides.removeAll { $0.entityId == entityId }
        }
    }

    private func startClimateOverrideLoop() {
        climateOverrideTask?.cancel()
        climateOverrideTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 15_000_000_000)
                guard !Task.isCancelled, let self else { break }
                guard self.haState.link == .online else { continue }
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                let expired = ClimateIntelligence.expiredOverrides(self.config.entities.climateOverrides, nowMs: nowMs)
                guard !expired.isEmpty else { continue }
                let expPairs = Set(expired.map { "\($0.entityId):\($0.untilMs)" })
                self.updateEntityConfigAndSync { ec in
                    ec.climateOverrides.removeAll { expPairs.contains("\($0.entityId):\($0.untilMs)") }
                }
                let restoreCalls = expired.flatMap { ClimateIntelligence.buildRestoreCalls($0) }
                if !restoreCalls.isEmpty {
                    await self.ha.executeServiceCalls(restoreCalls)
                }
                if self.haState.isAdmin && !self.useHaBrain {
                    let vts = HousingModesEngine.evaluateVirtualThermostats(self.config.entities.renter.virtualThermostats, entities: self.haState.entities)
                    let vtCalls = vts.compactMap(\.pendingCall)
                    if !vtCalls.isEmpty {
                        await self.ha.executeServiceCalls(vtCalls)
                    }
                    let curPromises = self.config.entities.promises
                    let due = curPromises.filter { p in
                        switch p.triggerKind {
                        case "at_time": return p.triggerAtMs > 0 && p.triggerAtMs <= nowMs
                        case "sunset": return self.haState.entities["sun.sun"]?.state.lowercased() == "below_horizon"
                        case "everyone_away":
                            let people = EntityResolver.people(in: self.haState.entities)
                            return !people.isEmpty && people.allSatisfy { $0.state.lowercased() != "home" }
                        case "entity_state":
                            guard !p.triggerConditionEntity.isEmpty else { return false }
                            return self.haState.entities[p.triggerConditionEntity]?.state.caseInsensitiveCompare(p.triggerConditionState) == .orderedSame
                        default: return false
                        }
                    }
                    if !due.isEmpty {
                        let dueIds = Set(due.map(\.id))
                        self.updateEntityConfigAndSync { ec in
                            ec.promises.removeAll { dueIds.contains($0.id) }
                        }
                        for p in due where !p.notifyOnly && !p.domain.isEmpty && !p.service.isEmpty {
                            let dataObj: JSONObject = (try? JSONDecoder().decode(JSONValue.self, from: Data(p.serviceDataJson.utf8)).objectValue) ?? [:]
                            try? await self.ha.callService(domain: p.domain, service: p.service, entityId: p.entityId, data: dataObj)
                        }
                    }
                }
            }
        }
    }

    func applyClimateOverridePlans(_ plans: [ClimateIntelligence.OverridePlan], undoLabel: String) {
        guard !plans.isEmpty else { return }
        Haptics.medium()
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let before = plans.compactMap { haState.entities[$0.override.entityId] }
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(before))
        let newIds = Set(plans.map(\.override.entityId))
        let newOverrides = plans.map(\.override)
        updateEntityConfigAndSync { ec in
            ec.climateOverrides = ec.climateOverrides.filter { $0.untilMs > nowMs && !newIds.contains($0.entityId) } + newOverrides
        }
        let calls = plans.flatMap(\.calls)
        if !calls.isEmpty {
            Task { await ha.executeServiceCalls(calls) }
        }
        if !restore.isEmpty {
            offerUndo(label: undoLabel, restoreCalls: restore)
        } else {
            showToast(undoLabel)
        }
    }

    func startClimateOverride(_ entity: Entity, kind: String, durationMinutes: Int) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let haF = haState.homeUnitSystem.isFahrenheit
        let outsideC = EntityResolver.currentWeatherTempC(config: config, entities: haState.entities, haIsFahrenheit: haF)
        let existing = ClimateIntelligence.activeOverrideFor(entity.id, in: config.entities.climateOverrides, nowMs: nowMs)
        guard let plan = ClimateIntelligence.buildOverridePlan(
            entity: entity,
            outsideTempC: outsideC,
            kind: kind,
            durationMinutes: durationMinutes,
            nowMs: nowMs,
            existingOverride: existing,
            haIsFahrenheit: haF,
            unitPrefs: unitPrefs
        ) else { return }
        recordTouch(entity.id)
        applyClimateOverridePlans([plan], undoLabel: plan.summary)
    }

    func extendClimateOverride(_ entityId: String, addMinutes: Int) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let maxUntil = nowMs + Int64(12 * 3_600_000)
        Haptics.selection()
        updateEntityConfigAndSync { ec in
            for idx in ec.climateOverrides.indices {
                if ec.climateOverrides[idx].entityId == entityId && ec.climateOverrides[idx].untilMs > nowMs {
                    ec.climateOverrides[idx].untilMs = min(ec.climateOverrides[idx].untilMs + Int64(addMinutes) * 60_000, maxUntil)
                }
            }
        }
    }

    func cancelClimateTimer(_ timerId: String) {
        Haptics.light()
        Task {
            do {
                try await ha.callService(domain: "timer", service: "cancel", entityId: timerId)
                showToast("Auto-off timer cancelled")
            } catch {
                showToast("Could not cancel timer: \(error.localizedDescription)")
            }
        }
    }

    func cancelClimateOverride(_ entityId: String) {
        guard let ov = config.entities.climateOverrides.first(where: { $0.entityId == entityId }) else { return }
        Haptics.light()
        updateEntityConfigAndSync { ec in
            ec.climateOverrides.removeAll { $0.entityId == entityId }
        }
        if ov.kind != ClimateIntelligence.kindAutoOff {
            let restoreCalls = ClimateIntelligence.buildRestoreCalls(ov)
            executeServiceCalls(restoreCalls, undoLabel: "Reverted \(ov.zoneName)")
        } else {
            showToast("Cancelled auto-off for \(ov.zoneName)")
        }
    }

    func applyTariffClimateAdvice(_ advice: ClimateIntelligence.TariffClimateAdvice) {
        applyClimateOverridePlans(advice.plans, undoLabel: advice.title)
    }

    func revertTariffClimateAdvice(_ advice: ClimateIntelligence.TariffClimateAdvice) {
        let targetKind = advice.isPeakShift ? ClimateIntelligence.kindPeakShift : ClimateIntelligence.kindPrecondition
        let matching = config.entities.climateOverrides.filter { $0.kind == targetKind }
        guard !matching.isEmpty else { return }
        Haptics.light()
        updateEntityConfigAndSync { ec in
            ec.climateOverrides.removeAll { $0.kind == targetKind }
        }
        let restoreCalls = matching.flatMap { ClimateIntelligence.buildRestoreCalls($0) }
        executeServiceCalls(restoreCalls, undoLabel: "Reverted \(advice.badge.lowercased())")
    }

    func updateTariffClimateConfig(_ next: TariffClimateConfig) {
        Haptics.selection()
        updateEntityConfigAndSync { ec in
            ec.tariffClimate = next
        }
    }

    func mitigateMouldRisk(_ risk: ClimateIntelligence.RoomMouldRisk, preferDry: Bool) {
        if !preferDry, let call = ClimateIntelligence.buildExhaustOnCall(risk) {
            executeServiceCalls([call], undoLabel: "\(risk.areaName): Exhaust on")
            return
        }
        if let plan = ClimateIntelligence.buildDryOverrideForRisk(
            risk,
            entities: haState.entities,
            activeOverrides: config.entities.climateOverrides,
            durationMinutes: 60,
            haIsFahrenheit: haState.homeUnitSystem.isFahrenheit,
            unitPrefs: unitPrefs
        ) {
            applyClimateOverridePlans([plan], undoLabel: "\(risk.areaName): Dry 1h")
        } else if let call = ClimateIntelligence.buildExhaustOnCall(risk) {
            executeServiceCalls([call], undoLabel: "\(risk.areaName): Exhaust on")
        }
    }

    func controlCover(_ entity: Entity, service: String) {
        Haptics.light()
        recordTouch(entity.id)
        Task {
            try? await ha.callService(domain: "cover", service: service, entityId: entity.id)
        }
    }

    func setCoverPosition(_ entity: Entity, position: Int) {
        let clamped = min(max(position, 0), 100)
        Haptics.selection()
        recordTouch(entity.id)
        Task {
            try? await ha.callService(
                domain: "cover",
                service: "set_cover_position",
                entityId: entity.id,
                data: ["position": .int(Int64(clamped))]
            )
        }
    }

    func setAllCovers(open: Bool) {
        let covers = houseCovers
        guard !covers.isEmpty else { return }
        Haptics.medium()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(covers))
        let ids = covers.map(\.id)
        for id in ids { recordTouch(id) }
        Task {
            try? await ha.callService(
                domain: "cover",
                service: open ? "open_cover" : "close_cover",
                entityIds: ids
            )
        }
        offerUndo(label: open ? "Opened all blinds" : "Closed all blinds", restoreCalls: restore)
    }

    func setFanPercentage(_ entity: Entity, pct: Int) {
        let clamped = min(max(pct, 0), 100)
        recordTouch(entity.id)
        Task {
            if clamped == 0 {
                try? await ha.callService(domain: "fan", service: "turn_off", entityId: entity.id)
            } else {
                try? await ha.callService(
                    domain: "fan",
                    service: "set_percentage",
                    entityId: entity.id,
                    data: ["percentage": .int(Int64(clamped))]
                )
            }
        }
    }

    func controlVacuum(_ entity: Entity, service: String) {
        Haptics.medium()
        recordTouch(entity.id)
        Task {
            try? await ha.callService(domain: "vacuum", service: service, entityId: entity.id)
        }
    }

    func pressButton(_ entityId: String) {
        guard let e = haState.entities[entityId] else { return }
        Haptics.light()
        recordTouch(entityId)
        Task {
            try? await ha.callService(domain: e.domain, service: "press", entityId: entityId)
        }
    }

    func setNumber(_ entityId: String, value: Double) {
        guard let e = haState.entities[entityId] else { return }
        Haptics.selection()
        recordTouch(entityId)
        Task {
            try? await ha.callService(
                domain: e.domain,
                service: "set_value",
                entityId: entityId,
                data: ["value": .double(value)]
            )
        }
    }

    func toggleById(_ entityId: String) {
        guard let entity = haState.entities[entityId] else { return }
        toggleEntity(entity)
    }

    func setFamilyMemberPause(personId: String, durationMinutes: Int) {
        Haptics.selection()
        let untilMs: Int64 = durationMinutes > 0
            ? Int64(Date().timeIntervalSince1970 * 1000) + Int64(durationMinutes) * 60_000
            : 0
        updateEntityConfig { ec in
            if untilMs > 0 {
                ec.familyLocator.pausedMembers[personId] = untilMs
            } else {
                ec.familyLocator.pausedMembers.removeValue(forKey: personId)
            }
        }
        showToast(untilMs > 0 ? "Location sharing paused" : "Location sharing resumed")
    }

    func executeServiceCalls(_ calls: [ServiceCallSpec], undoLabel: String? = nil) {
        guard !calls.isEmpty else { return }
        Haptics.medium()
        let affected = calls.compactMap { haState.entities[$0.entityId] }
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(affected))
        Task {
            await ha.executeServiceCalls(calls)
        }
        if let undoLabel, !restore.isEmpty {
            offerUndo(label: undoLabel, restoreCalls: restore)
        }
    }

    // MARK: - Household & Living Modes (#2–#10)

    var effectiveUiMode: String {
        UserAccessControl.effectiveUiMode(deviceMode: config.uiMode, policy: activeAccessPolicy)
    }

    var shouldHideExactGps: Bool {
        UserAccessControl.shouldHideExactGps(policy: activeAccessPolicy)
    }

    var batonStatuses: [HouseholdLivingEngine.BatonStatus] {
        HouseholdLivingEngine.evaluateBatons(
            config: config,
            entities: haState.entities,
            timeZone: haState.homeTimeZone,
            haBrainState: useHaBrain ? haState.haBrainState : nil
        )
    }

    var sharedApplianceSlots: [HousingModesEngine.SharedApplianceSlot] {
        HousingModesEngine.evaluateSharedAppliances(
            config: config,
            entities: haState.entities,
            haBrainState: useHaBrain ? haState.haBrainState : nil
        )
    }

    var safetyPlugAlerts: [HousingModesEngine.SafetyPlugAlert] {
        HousingModesEngine.evaluateSafetyPlugs(config: config, entities: haState.entities)
    }

    var petGuardianStatus: HouseholdLivingEngine.PetGuardianStatus? {
        HouseholdLivingEngine.evaluatePetGuardian(config: config, entities: haState.entities, areaOf: haState.areaOf)
    }

    var activeKidRoutines: [HouseholdLivingEngine.KidRoutineStatus] {
        HouseholdLivingEngine.evaluateKidRoutines(
            config.entities.kidRoutines,
            entities: haState.entities,
            rainSoon: false,
            outsideTempC: currentWeatherTempC,
            currentUserId: haState.currentUser?.id,
            timeZone: haState.homeTimeZone
        ).filter { $0.isActiveWindow || $0.doneCount > 0 || forcedKidMode }
    }

    var runningPlugCosts: [HousingModesEngine.RunningPlugCost] {
        let hour = homeCalendar.component(.hour, from: Date())
        return HousingModesEngine.computeRunningPlugCosts(config: config, entities: haState.entities, hourOfDay: hour)
    }

    var subMeterSplits: [HousingModesEngine.SubMeterUsage] {
        let hour = homeCalendar.component(.hour, from: Date())
        return HousingModesEngine.computeSubMeterSplits(config: config, entities: haState.entities, hourOfDay: hour)
    }

    var virtualThermostats: [HousingModesEngine.VirtualThermostatState] {
        HousingModesEngine.evaluateVirtualThermostats(config.entities.renter.virtualThermostats, entities: haState.entities)
    }

    func setDeviceUiMode(_ mode: String) {
        Haptics.selection()
        configStore.update { $0.uiMode = mode }
        config = configStore.current
    }

    func toggleAreaLights(_ summary: AreaSummary) {
        let off = summary.lightsOn > 0
        let ids = off ? summary.lightIds.filter { haState.entities[$0]?.isOn == true } : summary.lightIds
        guard !ids.isEmpty else { return }
        Task {
            try? await ha.callService(domain: "light", service: off ? "turn_off" : "turn_on", entityIds: ids)
        }
    }

    func turnOffEntity(_ entityId: String) {
        let domain = entityId.split(separator: ".").first.map(String.init) ?? "switch"
        Task {
            try? await ha.callService(domain: domain, service: "turn_off", entityId: entityId)
        }
    }

    func toggleBaton(_ status: HouseholdLivingEngine.BatonStatus) {
        let updated = HouseholdLivingEngine.toggleBaton(
            status.baton,
            currentlyDone: status.isDone,
            actorName: familySenderName
        )
        updateEntityConfigAndSync { ec in
            ec.batons.batons = ec.batons.batons.map { $0.id == updated.id ? updated : $0 }
        }
        if useHaBrain {
            let payload = HouseControlProtocol.ackBatonPayload(
                batonId: updated.id,
                title: updated.title,
                done: !status.isDone,
                actor: familySenderName
            )
            Task { [weak self] in
                _ = await self?.ha.callHaBrain(HouseControlProtocol.cmdAckBaton, payload: payload)
            }
        }
    }

    func saveBatons(_ next: [HouseholdBaton]) {
        updateEntityConfigAndSync { ec in
            ec.batons.batons = next
        }
    }

    func snoozeBatons() {
        let until = Int64(Date().timeIntervalSince1970 * 1000) + 3_600_000
        updateEntityConfigAndSync { ec in
            ec.batons.nudgesSnoozedUntilMs = until
        }
        showToast("Baton nudges snoozed for 1 hour")
    }

    func toggleKidRoutineStep(routineId: String, stepId: String) {
        let todayIso = Self.isoDayFormatter.string(from: Date())
        updateEntityConfigAndSync { ec in
            ec.kidRoutines = ec.kidRoutines.map { r in
                r.id == routineId ? HouseholdLivingEngine.toggleKidStep(r, stepId: stepId, todayIso: todayIso) : r
            }
        }
    }

    func enableStarterKidRoutines() {
        updateEntityConfigAndSync { ec in
            if ec.kidRoutines.isEmpty {
                ec.kidRoutines = [
                    HouseholdLivingEngine.starterKidMorningRoutine(),
                    HouseholdLivingEngine.starterKidBedtimeRoutine(),
                ]
            }
        }
        showToast("Added Morning & Bedtime routines")
    }

    func setPetGuardianEnabled(_ enabled: Bool) {
        updateEntityConfigAndSync { ec in
            ec.petGuardian.enabled = enabled
        }
    }

    // MARK: - Magical Home (#1, #3, #4, #6, #8, #9)

    var isVacationActive: Bool {
        EntityResolver.isVacationActive(config: config, entities: haState.entities)
    }

    var predictedActions: [PredictiveActionEngine.PredictedAction] {
        guard !isVacationActive else { return [] }
        return PredictiveActionEngine.evaluate(
            config: config,
            entities: visibleEntities,
            areas: haState.areas,
            areaOf: haState.areaOf,
            learning: predictiveLearning
        )
    }

    var activeLifeEventModes: [ActiveLifeEventMode] {
        LifeEventModesEngine.activeModes(config: config)
    }

    var stormSurvivalStatus: LifeEventModesEngine.StormSurvivalStatus {
        LifeEventModesEngine.evaluateStormSurvival(config: config, entities: haState.entities)
    }

    var fridgeShoppingTodoEntity: Entity? {
        CompoundConciergeEngine.resolveShoppingTodo(board: config.entities.fridgeBoard, entities: haState.entities)
    }

    func runPredictedAction(_ action: PredictiveActionEngine.PredictedAction) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let hour = homeCalendar.component(.hour, from: Date())
        var entry = predictiveLearning[action.id] ?? PredictiveActionEngine.ActionLearningEntry()
        entry.tapCount += 1
        entry.lastTapMs = nowMs
        entry.lastTapHourMask |= (1 << hour)
        predictiveLearning[action.id] = entry
        persistPredictiveLearning()
        executeServiceCalls(action.calls, undoLabel: action.undoLabel)
    }

    func dismissPredictedAction(_ action: PredictiveActionEngine.PredictedAction) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        var entry = predictiveLearning[action.id] ?? PredictiveActionEngine.ActionLearningEntry()
        entry.dismissCount += 1
        entry.lastDismissMs = nowMs
        predictiveLearning[action.id] = entry
        persistPredictiveLearning()
    }

    private func persistPredictiveLearning() {
        if let data = try? JSONEncoder().encode(predictiveLearning),
           let raw = String(data: data, encoding: .utf8) {
            UserDefaults.standard.set(raw, forKey: Self.predictiveLearningKey)
        }
    }

    func activateLifeEventMode(kind: String, areaId: String, durationMinutes: Int) {
        let plan = LifeEventModesEngine.buildActivationPlan(
            kind: kind,
            config: config,
            entities: haState.entities,
            areas: haState.areas,
            areaOf: haState.areaOf,
            areaId: areaId,
            personName: familySenderName,
            durationMinutes: durationMinutes
        )
        updateEntityConfigAndSync { ec in
            let kept = ec.lifeEventModes.activeModes.filter { !($0.kind == kind && (areaId.isBlank || $0.areaId == areaId)) }
            ec.lifeEventModes.activeModes = kept + [plan.mode]
        }
        if !plan.applyCalls.isEmpty {
            executeServiceCalls(plan.applyCalls, undoLabel: plan.summary)
        }
        showToast(plan.summary)
    }

    func endLifeEventMode(_ mode: ActiveLifeEventMode) {
        let restoreCalls = LifeEventModesEngine.buildRestoreCalls(mode: mode)
        updateEntityConfigAndSync { ec in
            ec.lifeEventModes.activeModes.removeAll { $0.id == mode.id }
        }
        if !restoreCalls.isEmpty {
            executeServiceCalls(restoreCalls)
        }
        showToast("Ended \(mode.label.isBlank ? mode.kind.capitalized : mode.label)")
    }

    func handoffAudio(sourceSpeakerId: String, targetSpeakerId: String) {
        guard let src = haState.entities[sourceSpeakerId],
              let dst = haState.entities[targetSpeakerId],
              let plan = ChoreographyEngine.buildAudioHandoff(source: src, target: dst) else { return }
        executeServiceCalls(plan.calls)
        showToast("Moved \(plan.mediaTitle) to \(plan.targetName)")
    }

    func refreshFridgeShoppingItems() {
        guard let tid = fridgeShoppingTodoEntity?.id else {
            fridgeShoppingItems = []
            return
        }
        Task {
            if let items = try? await ha.getTodoItems(entityId: tid) {
                fridgeShoppingItems = items
            }
        }
    }

    func addFridgeShoppingItem(_ text: String) {
        guard let tid = fridgeShoppingTodoEntity?.id else { return }
        fridgeShoppingItems.append(text)
        Task {
            try? await ha.callService(domain: "todo", service: "add_item", entityId: tid, data: ["item": .string(text)])
            try? await Task.sleep(nanoseconds: 500_000_000)
            refreshFridgeShoppingItems()
        }
    }

    func completeFridgeShoppingItem(_ item: String) {
        guard let tid = fridgeShoppingTodoEntity?.id else { return }
        fridgeShoppingItems.removeAll { $0 == item }
        Task {
            try? await ha.callService(domain: "todo", service: "update_item", entityId: tid, data: ["item": .string(item), "status": .string("completed")])
            try? await Task.sleep(nanoseconds: 500_000_000)
            refreshFridgeShoppingItems()
        }
    }

    func addFridgeSketch(_ note: FridgeSketchNote) {
        updateEntityConfigAndSync { ec in
            ec.fridgeBoard.sketches = Array(([note] + ec.fridgeBoard.sketches).prefix(8))
        }
    }

    func deleteFridgeSketch(_ id: String) {
        updateEntityConfigAndSync { ec in
            ec.fridgeBoard.sketches.removeAll { $0.id == id }
        }
    }

    func saveFridgeMeal(_ entry: MealPlanEntry) {
        updateEntityConfigAndSync { ec in
            ec.fridgeBoard.meals.removeAll { $0.dayOfWeek == entry.dayOfWeek }
            if !entry.title.isBlank {
                ec.fridgeBoard.meals.append(entry)
                ec.fridgeBoard.meals.sort { $0.dayOfWeek < $1.dayOfWeek }
            }
        }
    }

    func setChoreographyFlags(movieDim: Bool? = nil, doorbellPip: Bool? = nil, whisperNight: Bool? = nil) {
        updateEntityConfigAndSync { ec in
            if let m = movieDim { ec.choreography.movieDimEnabled = m }
            if let d = doorbellPip { ec.choreography.tvDoorbellPipEnabled = d }
            if let w = whisperNight { ec.whisperNightMode = w }
        }
    }

    func executeCompoundPlan(_ plan: CompoundConciergeEngine.CompoundPlan) {
        guard !plan.steps.isEmpty else { return }
        var directCalls: [ServiceCallSpec] = []
        var newPromises: [HousePromise] = []
        var newTimers: [SharedTimer] = []
        var addedTodo = false
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        for step in plan.steps {
            switch step.kind {
            case let .climateOverride(entityId, overrideKind, durationMinutes):
                if let ent = haState.entities[entityId] {
                    startClimateOverride(ent, kind: overrideKind, durationMinutes: durationMinutes)
                }
            case let .timedPromise(promise):
                newPromises.append(promise)
            case let .shoppingAdd(todoEntityId, itemText):
                addedTodo = true
                directCalls.append(ServiceCallSpec(domain: "todo", service: "add_item", entityId: todoEntityId, data: ["item": .string(itemText)]))
            case let .timer(label, durationSec):
                newTimers.append(SharedTimer(
                    id: "tm_\(nowMs)_\(newTimers.count)",
                    label: label,
                    durationSec: durationSec,
                    endEpochMs: nowMs + Int64(durationSec) * 1000,
                    createdBy: familySenderName
                ))
            case let .moodPaint(_, _, calls):
                directCalls.append(contentsOf: calls)
            case let .directService(calls):
                directCalls.append(contentsOf: calls)
            }
        }
        if !newPromises.isEmpty || !newTimers.isEmpty {
            updateEntityConfigAndSync { ec in
                ec.promises.append(contentsOf: newPromises)
                ec.sharedTimers.append(contentsOf: newTimers)
            }
        }
        if !directCalls.isEmpty {
            executeServiceCalls(directCalls, undoLabel: "Concierge (\(plan.steps.count) actions)")
            if addedTodo {
                Task {
                    try? await Task.sleep(nanoseconds: 700_000_000)
                    refreshFridgeShoppingItems()
                }
            }
        }
        showToast("Ran \(plan.steps.count) action\(plan.steps.count == 1 ? "" : "s")")
    }

    func togglePetManualArm() {
        updateEntityConfigAndSync { ec in
            ec.petGuardian.manualArmed.toggle()
        }
    }

    func setSharedApplianceQueueEnabled(_ enabled: Bool) {
        updateEntityConfigAndSync { ec in
            ec.sharedLiving.enabled = enabled
        }
    }

    func claimSharedAppliance(entityId: String, name: String, asNext: Bool) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let me = familySenderName
        updateEntityConfigAndSync { ec in
            let existing = ec.sharedLiving.applianceClaims.first(where: { $0.entityId == entityId })
            let nextClaim: ApplianceClaim
            if asNext {
                var c = existing ?? ApplianceClaim(entityId: entityId, applianceName: name)
                c.nextInQueue = me
                nextClaim = c
            } else {
                nextClaim = ApplianceClaim(
                    entityId: entityId,
                    applianceName: name,
                    claimedBy: me,
                    claimedAtMs: nowMs,
                    nextInQueue: (existing?.nextInQueue == me ? "" : existing?.nextInQueue) ?? ""
                )
            }
            ec.sharedLiving.applianceClaims.removeAll { $0.entityId == entityId }
            ec.sharedLiving.applianceClaims.append(nextClaim)
        }
        if useHaBrain && !asNext {
            let payload = HouseControlProtocol.claimAppliancePayload(
                entityId: entityId,
                applianceName: name,
                actor: me
            )
            Task { [weak self] in
                _ = await self?.ha.callHaBrain(HouseControlProtocol.cmdClaimAppliance, payload: payload)
            }
        }
    }

    func nudgeSharedAppliance(_ slot: HousingModesEngine.SharedApplianceSlot) {
        let who = slot.claimedBy.isEmpty ? "everyone" : slot.claimedBy
        let msg = "Friendly nudge for \(who): \(slot.name) (\(slot.stateLabel)) is ready to unload!"
        Task {
            _ = try? await sendFamilyMessage(to: FamilyMessaging.familyGroupId, recipientName: "Family Chat", text: msg)
            showToast("Sent friendly nudge to Family Chat")
        }
    }

    func toggleVirtualThermostat(_ id: String) {
        updateEntityConfigAndSync { ec in
            for idx in ec.renter.virtualThermostats.indices where ec.renter.virtualThermostats[idx].id == id {
                ec.renter.virtualThermostats[idx].enabled.toggle()
            }
        }
    }

    func setVirtualThermostatTarget(_ id: String, targetC: Double) {
        updateEntityConfigAndSync { ec in
            for idx in ec.renter.virtualThermostats.indices where ec.renter.virtualThermostats[idx].id == id {
                ec.renter.virtualThermostats[idx].targetTempC = targetC
            }
        }
    }

    func saveGuestStay(_ next: GuestStayConfig) {
        updateEntityConfigAndSync { ec in
            ec.guestStay = next
        }
    }

    func callFamilyAlert() {
        let msg = "\(familySenderName) pressed Call Family — please check in."
        Task {
            _ = try? await sendFamilyMessage(to: FamilyMessaging.familyGroupId, recipientName: "Family Chat", text: msg)
            showToast("Family alert sent to everyone")
        }
    }

    func addHomeProfile(_ profile: HomeProfile, token: String) async {
        await auth.saveHomeToken(homeId: profile.id, token: token)
        configStore.update { cur in
            cur.savedHomes.removeAll { $0.id == profile.id }
            cur.savedHomes.append(profile)
        }
        config = configStore.current
        if profile.role == "care" {
            await refreshCareHomeGlances()
        }
    }

    func switchHomeProfile(_ profile: HomeProfile) async {
        let prevId = config.activeHomeId.isBlank ? "primary" : config.activeHomeId
        let ok = await auth.activateHomeProfileToken(previousHomeId: prevId, targetHomeId: profile.id)
        guard ok || profile.id == prevId else {
            showToast("No access token stored for \(profile.name)")
            return
        }
        configStore.update { cur in
            if !cur.savedHomes.contains(where: { $0.id == prevId }) {
                cur.savedHomes.append(
                    HomeProfile(
                        id: prevId,
                        name: cur.homeName.isBlank ? "Primary Home" : cur.homeName,
                        role: "primary",
                        haLocalUrl: cur.haLocalUrl,
                        haRemoteUrl: cur.haRemoteUrl
                    )
                )
            }
            cur.activeHomeId = profile.id
            cur.homeName = profile.name
            cur.haLocalUrl = profile.haLocalUrl
            cur.haRemoteUrl = profile.haRemoteUrl
        }
        config = configStore.current
        await endpoints.reset()
        await ha.reconnect()
        showToast("Switched to \(profile.name)")
    }

    func deleteHomeProfile(_ id: String) async {
        await auth.deleteHomeToken(homeId: id)
        configStore.update { cur in
            cur.savedHomes.removeAll { $0.id == id }
        }
        config = configStore.current
        careHomeGlances.removeAll { $0.profileId == id }
    }

    func refreshCareHomeGlances() async {
        let careHomes = config.savedHomes.filter { $0.role == "care" }
        guard !careHomes.isEmpty else {
            careHomeGlances = []
            return
        }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        var out: [HousingModesEngine.CareHomeGlance] = []
        for prof in careHomes {
            let res = await auth.fetchCareHomeStates(profile: prof)
            switch res {
            case .success(let states):
                out.append(HousingModesEngine.evaluateCareHomeSnapshot(profile: prof, states: states, nowMs: nowMs, timeZone: haState.homeTimeZone))
            case .failure:
                out.append(
                    HousingModesEngine.CareHomeGlance(
                        profileId: prof.id,
                        homeName: prof.name,
                        level: .offline,
                        headline: "Unable to reach right now",
                        detail: "Check network or access token",
                        checkedAtMs: nowMs
                    )
                )
            }
        }
        careHomeGlances = out
    }

    private func startCareHomePollLoop() {
        careHomePollTask?.cancel()
        careHomePollTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { break }
                if self.config.savedHomes.contains(where: { $0.role == "care" }) {
                    await self.refreshCareHomeGlances()
                }
                try? await Task.sleep(nanoseconds: 300_000_000_000)
            }
        }
    }

    // MARK: - Quick House Routines

    func runGoodnight() {
        Haptics.medium()
        let onLights = allIndividualLights.filter(\.isOn)
        let openCovers = houseCovers.filter { $0.state == "open" || $0.state == "opening" }
        let affected = onLights + openCovers
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(affected))

        Task {
            if !onLights.isEmpty {
                try? await ha.callService(domain: "light", service: "turn_off", entityIds: onLights.map(\.id))
            }
            if !openCovers.isEmpty {
                try? await ha.callService(domain: "cover", service: "close_cover", entityIds: openCovers.map(\.id))
            }
            if let lock = EntityResolver.primaryLock(config: config, entities: haState.entities),
               lock.state != "locked" {
                try? await ha.callService(domain: "lock", service: "lock", entityId: lock.id)
            }
        }
        if !restore.isEmpty {
            offerUndo(label: "Goodnight routine", restoreCalls: restore)
        } else {
            showToast("Goodnight routine sent")
        }
    }

    func runLeaveHome() {
        Haptics.medium()
        let onLights = allIndividualLights.filter(\.isOn)
        let activeClimates = houseClimates.filter { $0.available && $0.state != "off" }
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(onLights + activeClimates))

        Task {
            if !onLights.isEmpty {
                try? await ha.callService(domain: "light", service: "turn_off", entityIds: onLights.map(\.id))
            }
            if !activeClimates.isEmpty {
                try? await ha.callService(
                    domain: "climate",
                    service: "set_hvac_mode",
                    entityIds: activeClimates.map(\.id),
                    data: ["hvac_mode": .string("off")]
                )
            }
            if let lock = EntityResolver.primaryLock(config: config, entities: haState.entities),
               lock.state != "locked" {
                try? await ha.callService(domain: "lock", service: "lock", entityId: lock.id)
            }
        }
        if !restore.isEmpty {
            offerUndo(label: "Leave home routine", restoreCalls: restore)
        } else {
            showToast("Leave home routine sent")
        }
    }

    // MARK: - Favorites & Saved Moods

    func togglePinnedFavorite(_ entityId: String) {
        Haptics.selection()
        configStore.update { cfg in
            if let idx = cfg.entities.pinnedFavorites.firstIndex(of: entityId) {
                cfg.entities.pinnedFavorites.remove(at: idx)
            } else {
                cfg.entities.pinnedFavorites.append(entityId)
            }
        }
    }

    func captureMood(name: String, areaId: String? = nil) {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        let candidates: [Entity]
        if let areaId {
            candidates = visibleEntities.values.filter {
                haState.areaOf[$0.id] == areaId && SceneSnapshotter.moodDomains.contains($0.domain)
            }
        } else {
            candidates = visibleEntities.values.filter {
                SceneSnapshotter.moodDomains.contains($0.domain) && ($0.isOn || $0.domain == "cover")
            }
        }
        let captured = SceneSnapshotter.captureAll(candidates)
        guard !captured.isEmpty else {
            showToast("No controllable entities found to capture")
            return
        }
        let scene = SavedScene(
            id: SceneSnapshotter.makeSceneId(name: trimmed),
            name: trimmed,
            icon: areaId == nil ? "sparkles" : "lamp.floor.fill",
            states: captured,
            createdAt: Int64(Date().timeIntervalSince1970 * 1000)
        )
        configStore.update { cfg in
            cfg.entities.savedScenes.append(scene)
        }
        Haptics.success()
        showToast("Saved mood \"\(trimmed)\" (\(captured.count) entities)")
    }

    func applySavedScene(_ scene: SavedScene) {
        let targetEntities = scene.states.compactMap { haState.entities[$0.entityId] }
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(targetEntities))
        let applyCalls = SceneSnapshotter.buildRestoreCalls(scene.states)
        Haptics.medium()
        Task {
            await ha.executeServiceCalls(applyCalls)
        }
        offerUndo(label: "Mood \"\(scene.name)\"", restoreCalls: restore)
    }

    func deleteSavedScene(_ id: String) {
        configStore.update { cfg in
            cfg.entities.savedScenes.removeAll { $0.id == id }
        }
    }

    // MARK: - Intercom, Shared Timers, Local Alarms & Ambient Idle

    private func showIncomingIntercomBanner(_ ev: IntercomEvent) {
        incomingBannerTask?.cancel()
        activeIncomingIntercom = ev
        incomingBannerTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 10_000_000_000)
            guard !Task.isCancelled else { return }
            if self?.activeIncomingIntercom?.id == ev.id {
                self?.activeIncomingIntercom = nil
            }
        }
    }

    func dismissIncomingIntercom() {
        incomingBannerTask?.cancel()
        activeIncomingIntercom = nil
    }

    func sendTextIntercom(
        targetId: String,
        speakerIds: [String] = [],
        personIds: [String] = [],
        includeDevices: Bool = false,
        volumeLevel: Double? = nil,
        duckAndResume: Bool = true,
        message: String
    ) async {
        let speakers = EntityResolver.intercomSpeakers(
            config: config,
            entities: visibleEntities,
            platformOf: haState.platformOf,
            deviceOf: haState.deviceOf,
            areaOf: haState.areaOf
        )
        let ttsEntity = EntityResolver.primaryTtsEntity(entities: haState.entities)?.id
        let targetSpeakerIds: [String]
        if !speakerIds.isEmpty {
            targetSpeakerIds = speakerIds
        } else if targetId == "all" {
            targetSpeakerIds = speakers.map(\.id)
        } else if targetId == "devices" || targetId == "family" || !personIds.isEmpty {
            targetSpeakerIds = []
        } else {
            targetSpeakerIds = [targetId]
        }

        let targetLabel: String = {
            if !speakerIds.isEmpty || !personIds.isEmpty {
                var parts: [String] = []
                if speakerIds.count == 1 { parts.append(haState.entities[speakerIds[0]]?.name ?? speakerIds[0]) }
                else if speakerIds.count > 1 { parts.append("\(speakerIds.count) speakers") }
                if includeDevices { parts.append("Consoles") }
                if personIds.count == 1 {
                    parts.append(personIds[0] == FamilyMessaging.familyGroupId ? "Family Chat" : (haState.entities[personIds[0]]?.name ?? "Family"))
                } else if personIds.count > 1 {
                    parts.append("\(personIds.count) people")
                }
                return parts.joined(separator: " + ")
            }
            if targetId == "all" { return "All" }
            if targetId == "devices" { return "Consoles" }
            if targetId == "family" { return "Family Chat" }
            return haState.entities[targetId]?.name ?? targetId
        }()

        if !targetSpeakerIds.isEmpty {
            try? await ha.speakTts(
                speakerIds: targetSpeakerIds,
                message: message,
                ttsEntityId: ttsEntity,
                broadcastVolume: volumeLevel,
                duckAndResume: duckAndResume
            )
        }
        let destPeople = personIds.isEmpty && targetId == "family" ? [FamilyMessaging.familyGroupId] : personIds
        for pid in destPeople {
            let pName = pid == FamilyMessaging.familyGroupId ? "Family Chat" : (haState.entities[pid]?.name ?? pid)
            _ = try? await sendFamilyMessage(to: pid, recipientName: pName, text: message)
        }
        if includeDevices || targetId == "all" || targetId == "devices" || (targetSpeakerIds.isEmpty && destPeople.isEmpty) {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            let payload: JSONObject = [
                "id": .string("ic_\(nowMs)"),
                "sender": .string(haState.currentUser?.name ?? intercomAudio.senderName),
                "sender_id": .string(intercomAudio.deviceId),
                "target": .string(targetId == "all" ? "all" : "devices"),
                "message": .string(message),
                "ts": .int(nowMs),
            ]
            try? await ha.fireEvent(eventType: AppConfig.haIntercomEventType, data: payload)
        }
        Haptics.success()
        showToast("Sent announcement to \(targetLabel)")
    }

    func sendVoiceIntercom(
        targetId: String,
        speakerIds: [String] = [],
        personIds: [String] = [],
        includeDevices: Bool = false,
        playChime: Bool = true,
        volumeLevel: Double? = nil,
        duckAndResume: Bool = true,
        clip: RecordedVoiceClip
    ) async {
        let speakers = EntityResolver.intercomSpeakers(
            config: config,
            entities: visibleEntities,
            platformOf: haState.platformOf,
            deviceOf: haState.deviceOf,
            areaOf: haState.areaOf
        )
        let targetSpeakerIds: [String]
        if !speakerIds.isEmpty {
            targetSpeakerIds = speakerIds
        } else if targetId == "all" {
            targetSpeakerIds = speakers.map(\.id)
        } else if targetId == "devices" || targetId == "family" || !personIds.isEmpty {
            targetSpeakerIds = []
        } else {
            targetSpeakerIds = [targetId]
        }
        let destPeople = personIds.isEmpty && targetId == "family" ? [FamilyMessaging.familyGroupId] : personIds
        let needsConsoleEvent = includeDevices || targetId == "all" || targetId == "devices" || (targetSpeakerIds.isEmpty && destPeople.isEmpty)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        var parts: [String] = []
        if !targetSpeakerIds.isEmpty || needsConsoleEvent {
            let prepared: (data: Data, mimeType: String, ext: String) = (!targetSpeakerIds.isEmpty && playChime)
                ? IntercomAudioEngine.prependChimeToM4aAsWav(clip.data)
                : (clip.data, clip.mimeType, clip.fileExtension)
            let fileName = "intercom_\(nowMs).\(prepared.ext)"
            guard let mediaContentId = try? await ha.uploadLocalMedia(fileName: fileName, bytes: prepared.data, mimeType: prepared.mimeType) else {
                Haptics.warning()
                showToast("Could not upload voice note to Home Assistant")
                return
            }
            if !targetSpeakerIds.isEmpty {
                if let report = try? await ha.broadcastMediaToSpeakers(
                    speakerIds: targetSpeakerIds,
                    mediaContentId: mediaContentId,
                    mimeType: prepared.mimeType,
                    durationMs: clip.durationMs + (playChime ? 500 : 0),
                    broadcastVolume: volumeLevel,
                    duckAndResume: duckAndResume
                ) {
                    parts.append(report.totalCount == 1 ? (haState.entities[report.succeededIds[0]]?.name ?? "Speaker") : "\(report.succeededIds.count)/\(report.totalCount) speakers")
                }
            }
            if needsConsoleEvent {
                let payload: JSONObject = [
                    "id": .string("ic_\(nowMs)"),
                    "sender": .string(haState.currentUser?.name ?? intercomAudio.senderName),
                    "sender_id": .string(intercomAudio.deviceId),
                    "target": .string(targetId == "all" ? "all" : "devices"),
                    "message": .string(FamilyMessaging.voiceNoteSummaryText(durationSec: clip.durationSec)),
                    "media_content_id": .string(mediaContentId),
                    "ts": .int(nowMs),
                ]
                try? await ha.fireEvent(eventType: AppConfig.haIntercomEventType, data: payload)
                if targetSpeakerIds.isEmpty { parts.append("Consoles") }
            }
        }

        if !destPeople.isEmpty {
            var sharedId: String? = haState.isAdmin
                ? (try? await ha.uploadLocalMedia(fileName: "fmsg_\(nowMs).m4a", bytes: clip.data, mimeType: "audio/mp4"))
                : nil
            for pid in destPeople {
                let pName = pid == FamilyMessaging.familyGroupId ? "Family Chat" : (haState.entities[pid]?.name ?? pid)
                if let sent = try? await ha.sendFamilyVoiceMessage(
                    senderPersonId: familySenderId,
                    senderName: familySenderName,
                    senderDeviceId: intercomAudio.deviceId,
                    recipientPersonId: pid,
                    recipientName: pName,
                    audioBytes: clip.data,
                    durationSec: clip.durationSec,
                    waveform: clip.waveform,
                    preUploadedMediaId: sharedId
                ), sharedId == nil, !sent.audioMediaId.isEmpty {
                    sharedId = sent.audioMediaId
                }
            }
            parts.append(destPeople.count == 1 ? (destPeople[0] == FamilyMessaging.familyGroupId ? "Family Chat" : (haState.entities[destPeople[0]]?.name ?? "Family")) : "\(destPeople.count) people")
        }

        Haptics.success()
        showToast("Voice sent to \(parts.isEmpty ? targetId : parts.joined(separator: " + "))")
    }

    func addSharedTimer(label: String, durationSec: Int) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let timer = SharedTimer(
            id: "timer_\(nowMs)",
            label: label,
            durationSec: durationSec,
            endEpochMs: nowMs + Int64(durationSec) * 1000,
            pausedRemainingSec: 0,
            createdBy: haState.currentUser?.name ?? intercomAudio.senderName,
            dismissed: false
        )
        configStore.update { cfg in
            cfg.entities.sharedTimers.append(timer)
        }
        Haptics.success()
        showToast("Started \(label)")
    }

    func togglePauseSharedTimer(_ id: String, nowMs: Int64) {
        Haptics.selection()
        configStore.update { cfg in
            guard let idx = cfg.entities.sharedTimers.firstIndex(where: { $0.id == id }) else { return }
            var timer = cfg.entities.sharedTimers[idx]
            if timer.isPaused {
                timer.endEpochMs = nowMs + Int64(timer.pausedRemainingSec) * 1000
                timer.pausedRemainingSec = 0
            } else {
                timer.pausedRemainingSec = timer.remainingSec(nowMs: nowMs)
                timer.endEpochMs = 0
            }
            cfg.entities.sharedTimers[idx] = timer
        }
    }

    func deleteSharedTimer(_ id: String) {
        Haptics.light()
        configStore.update { cfg in
            cfg.entities.sharedTimers.removeAll { $0.id == id }
        }
    }

    func addLocalAlarm(_ alarm: LocalAlarm) {
        localAlarms.append(alarm)
        scheduleNotification(for: alarm)
        Haptics.success()
        showToast("Saved alarm for \(String(format: "%02d:%02d", alarm.hour, alarm.minute))")
    }

    func setLocalAlarmEnabled(_ id: String, enabled: Bool) {
        guard let idx = localAlarms.firstIndex(where: { $0.id == id }) else { return }
        localAlarms[idx].enabled = enabled
        localAlarms[idx].snoozedUntilMs = 0
        if enabled {
            scheduleNotification(for: localAlarms[idx])
        } else {
            UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: [id])
        }
    }

    func deleteLocalAlarm(_ id: String) {
        localAlarms.removeAll { $0.id == id }
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: [id])
    }

    func snoozeLocalAlarm(_ id: String, minutes: Int) {
        guard let idx = localAlarms.firstIndex(where: { $0.id == id }) else { return }
        localAlarms[idx].snoozedUntilMs = Int64(Date().addingTimeInterval(Double(minutes) * 60.0).timeIntervalSince1970 * 1000)
    }

    func dismissLocalAlarm(_ id: String, at date: Date) {
        guard let idx = localAlarms.firstIndex(where: { $0.id == id }) else { return }
        localAlarms[idx].lastFiredKey = AlarmEvaluator.fireKey(for: date)
        localAlarms[idx].snoozedUntilMs = 0
        if localAlarms[idx].weekdays.isEmpty {
            localAlarms[idx].enabled = false
        }
    }

    private func persistLocalAlarms() {
        if let data = try? JSONEncoder().encode(localAlarms),
           let str = String(data: data, encoding: .utf8) {
            defaults.set(str, forKey: Self.localAlarmsKey)
        }
    }

    private func scheduleNotification(for alarm: LocalAlarm) {
        let alarmCopy = alarm
        Task {
            let center = UNUserNotificationCenter.current()
            let granted = (try? await center.requestAuthorization(options: [.alert, .sound])) ?? false
            guard granted else { return }
            let content = UNMutableNotificationContent()
            content.title = alarmCopy.label.isEmpty ? "House Control Alarm" : alarmCopy.label
            content.body = String(format: "%02d:%02d", alarmCopy.hour, alarmCopy.minute)
            content.sound = .default
            var comps = DateComponents()
            comps.hour = alarmCopy.hour
            comps.minute = alarmCopy.minute
            let trigger = UNCalendarNotificationTrigger(dateMatching: comps, repeats: !alarmCopy.weekdays.isEmpty)
            let req = UNNotificationRequest(identifier: alarmCopy.id, content: content, trigger: trigger)
            try? await center.add(req)
        }
    }

    func resetAmbientIdleTimer() {
        idleAmbientTask?.cancel()
        guard ambientIdleMinutes > 0, signedIn, config.setupComplete else { return }
        let mins = UInt64(ambientIdleMinutes)
        idleAmbientTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: mins * 60_000_000_000)
            guard !Task.isCancelled, let self else { return }
            if !self.showAmbientMode && !self.showSettings && !self.showSetupWizard {
                self.showAmbientMode = true
            }
        }
    }

    // MARK: - WidgetKit & Siri Pending Route Sync

    func syncWidgetSnapshot(forceReload: Bool) {
        let now = Date()
        if !forceReload && now.timeIntervalSince(lastWidgetSyncAt) < 20.0 {
            return
        }
        lastWidgetSyncAt = now
        let widgetSnap = WidgetSnapshotBuilder.build(
            config: config,
            entities: visibleEntities,
            areas: Dictionary(uniqueKeysWithValues: visibleAreas.map { ($0.id, $0) }),
            areaOf: haState.areaOf,
            hiddenIds: haState.hiddenIds,
            isOnline: haState.link == .online,
            isRestricted: isRestrictedSession,
            haUnitSystem: haState.homeUnitSystem
        )
        widgetSnapshotStore.save(widgetSnap)
        if watchBridge.needsSnapshotPush {
            let cfgSnapshot = config
            let homeLabel = homeName
            let canSyncWatchCreds = !isRestrictedSession && (haState.isAdmin || haState.policyReady)
            Task { [weak self] in
                guard let self else { return }
                let creds = canSyncWatchCreds
                    ? await self.auth.exportForWatchSync(config: cfgSnapshot, homeName: homeLabel)
                    : nil
                self.watchBridge.pushSnapshotIfNeeded(widgetSnap, credentials: creds)
            }
        }
        if forceReload || now.timeIntervalSince(lastWidgetReloadAt) >= 20.0 {
            lastWidgetReloadAt = now
            WidgetCenter.shared.reloadAllTimelines()
        }
        syncLiveActivityIfNeeded(snapshot: widgetSnap)
    }

    private func syncLiveActivityIfNeeded(snapshot: WidgetSnapshot) {
        #if canImport(ActivityKit)
        guard #available(iOS 16.2, *) else { return }
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        if isRestrictedSession {
            for act in Activity<HouseActivityAttributes>.activities {
                Task { await act.end(nil, dismissalPolicy: .immediate) }
            }
            return
        }

        let desired: (kind: String, title: String, route: String, state: HouseActivityAttributes.ContentState)? = {
            if let evName = snapshot.evName, snapshot.evState == "Charging" {
                let pct = snapshot.evBatteryPct.map { Int($0.rounded()) }
                let rangeText = snapshot.evRangeKm.map {
                    "\(HouseUnits.formatDistanceKm($0, imperial: unitPrefs.isImperialDistance)) range"
                } ?? "Charging at home"
                return (
                    kind: "ev_charging",
                    title: evName,
                    route: "energy",
                    state: HouseActivityAttributes.ContentState(
                        statusLine: pct.map { "Charging · \($0)%" } ?? "EV Charging",
                        subtitle: rangeText,
                        progress: snapshot.evBatteryPct.map { min(max($0 / 100.0, 0), 1) },
                        badge: pct.map { "\($0)%" } ?? "EV"
                    )
                )
            }
            if let cycle = activeApplianceCycles.first {
                return (
                    kind: "appliance",
                    title: cycle.name,
                    route: "devices",
                    state: HouseActivityAttributes.ContentState(
                        statusLine: cycle.status,
                        subtitle: homeName,
                        progress: nil,
                        badge: "ACTIVE"
                    )
                )
            }
            if let ov = activeClimateOverrides.first {
                let remMin = max(1, Int((ov.untilMs - Int64(Date().timeIntervalSince1970 * 1000)) / 60_000))
                return (
                    kind: "climate_override",
                    title: ov.zoneName,
                    route: "climate",
                    state: HouseActivityAttributes.ContentState(
                        statusLine: ov.label.isBlank ? ov.kind.capitalized : ov.label,
                        subtitle: "\(remMin)m remaining",
                        progress: nil,
                        badge: "\(remMin)m"
                    )
                )
            }
            return nil
        }()

        let existing = Activity<HouseActivityAttributes>.activities
        guard let target = desired else {
            for act in existing {
                Task { await act.end(nil, dismissalPolicy: .default) }
            }
            return
        }
        if let current = existing.first(where: { $0.attributes.kind == target.kind && $0.attributes.title == target.title }) {
            Task {
                await current.update(ActivityContent(state: target.state, staleDate: Date().addingTimeInterval(600)))
            }
        } else {
            for act in existing {
                Task { await act.end(nil, dismissalPolicy: .immediate) }
            }
            let attrs = HouseActivityAttributes(kind: target.kind, title: target.title, deepLinkRoute: target.route)
            _ = try? Activity.request(
                attributes: attrs,
                content: ActivityContent(state: target.state, staleDate: Date().addingTimeInterval(600)),
                pushType: nil
            )
        }
        #endif
    }

    private func handleGeofenceLocation(_ location: CLLocation) {
        guard location.horizontalAccuracy >= 0 && location.horizontalAccuracy <= 220 else { return }
        guard let homeZone = haState.entities["zone.home"],
              let homeLat = homeZone.double("latitude"),
              let homeLon = homeZone.double("longitude") else { return }
        let radius = min(max(homeZone.double("radius") ?? 100.0, 30.0), 2_000.0)
        let homeLoc = CLLocation(latitude: homeLat, longitude: homeLon)
        let dist = location.distance(from: homeLoc)
        let exitThreshold = radius + max(35.0, radius * 0.25)
        let enterThreshold = max(25.0, radius - 10.0)

        guard let wasInside = geofenceInsideHome else {
            geofenceInsideHome = (dist <= radius)
            return
        }

        let now = Date()
        if wasInside && dist > exitThreshold {
            geofenceInsideHome = false
            guard now.timeIntervalSince(lastGeofenceExitNotifyAt) >= 900 else { return }
            let report = HouseholdLivingEngine.evaluatePreFlightCheck(config: config, entities: visibleEntities)
            if !report.allClear {
                lastGeofenceExitNotifyAt = now
                postLocalGeofenceAlert(
                    id: "geofence_preflight",
                    title: "Leaving Home · Pre-Flight Check",
                    body: "\(report.headline): \(report.items.map(\.title).joined(separator: " · "))"
                )
            }
        } else if !wasInside && dist <= enterThreshold {
            geofenceInsideHome = true
            guard now.timeIntervalSince(lastGeofenceEnterNotifyAt) >= 900 else { return }
            guard !isRestrictedSession, haState.isAdmin, config.entities.departureArrival.autoLatePathway else { return }
            let homeCount = EntityResolver.people(entities: visibleEntities).filter {
                $0.state.caseInsensitiveCompare("home") == .orderedSame
            }.count
            let hour = homeCalendar.component(.hour, from: now)
            let arrival = HouseholdLivingEngine.buildArrivalChoreography(
                config: config,
                entities: visibleEntities,
                isFirstHome: homeCount == 0,
                hourOfDay: hour
            )
            if !arrival.calls.isEmpty {
                lastGeofenceEnterNotifyAt = now
                Task { @MainActor [weak self] in
                    await self?.ha.executeServiceCalls(arrival.calls)
                }
                postLocalGeofenceAlert(
                    id: "geofence_arrival",
                    title: "Welcome Home",
                    body: arrival.label
                )
            }
        }
    }

    private func postLocalGeofenceAlert(id: String, title: String, body: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        let req = UNNotificationRequest(identifier: id, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(req)
    }

    func syncToAppleWatch(force: Bool = true) async {
        guard signedIn, config.hasHaUrl else { return }
        let blocked = forcedKidMode || (!haState.isAdmin && !haState.policyReady)
        if blocked {
            watchBridge.clearWatchCredentials()
            return
        }
        guard let payload = await auth.exportForWatchSync(config: config, homeName: homeName) else { return }
        let snap = widgetSnapshotStore.load()
        watchBridge.pushCredentials(payload, snapshot: snap, force: force)
    }

    func consumePendingIntentRoute() {
        let shared = HouseSharedGroup.sharedDefaults()
        guard let dest = shared.string(forKey: "house_console.pending_route")?.lowercased() else { return }
        shared.removeObject(forKey: "house_console.pending_route")
        switch dest {
        case "house", "3d":
            if canUse3D { open3DHouse = true }
        case "search":
            showQuickSearch = true
        case "assistant":
            if !isRestrictedSession { showAssistant = true }
        case "intercom":
            showIntercom = true
        default:
            navigateToSpaceKey(dest)
        }
    }
}

private final class HomeGeofenceCoordinator: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private let onLocation: @MainActor (CLLocation) -> Void

    init(onLocation: @escaping @MainActor (CLLocation) -> Void) {
        self.onLocation = onLocation
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = 40
        let status = manager.authorizationStatus
        if status == .authorizedAlways || status == .authorizedWhenInUse {
            manager.startMonitoringSignificantLocationChanges()
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        if status == .authorizedAlways || status == .authorizedWhenInUse {
            manager.startMonitoringSignificantLocationChanges()
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let latest = locations.last else { return }
        let callback = onLocation
        Task { @MainActor in
            callback(latest)
        }
    }
}

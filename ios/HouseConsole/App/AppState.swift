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
    let tlsPinStore: TlsPinStore
    let intercomAudio = IntercomAudioEngine()
    let oauthCoordinator = OAuthSessionCoordinator()
    let watchBridge = WatchConnectivityBridge()
    private let networkObserver = NetworkChangeObserver()
    let defaults = UserDefaults.standard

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
    var activeAccessPolicy: UserAccessPolicy? = nil
    var selfPersonId: String? = nil
    var selfPersonRole: PersonRole = .unspecified
    var visibleAreas: [Area] = []
    var visibleEntities: [String: Entity] = [:]
    var areaSummaries: [AreaSummary] = []
    var lightRooms: [LightRoom] = []
    var allIndividualLights: [Entity] = []
    var lightsOnCount: Int = 0
    var houseClimates: [Entity] = []
    var houseCovers: [Entity] = []
    var tabBadges: [ConsoleTab: Int] = [:]
    var tabAttentionByTab: [ConsoleTab: [TabAttentionItem]] = [:]
    var criticalTabs: Set<ConsoleTab> = []
    var dismissedAttentionIds: Set<String> = []
    var mouldRisks: [ClimateIntelligence.RoomMouldRisk] = []
    var mouldDismissRevision: Int = 0
    var tariffClimateAdvice: ClimateIntelligence.TariffClimateAdvice? = nil

    func dismissAttention(_ id: String) {
        dismissedAttentionIds.insert(id)
        rebuildDerivedCaches()
    }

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
    var familyChatInitialPeerId: String?; var familyChatFocusMessageId: String?
    var showTimersAlarms: Bool = false
    var showAmbientMode: Bool = false
    var showLivingModesHub: Bool = false
    var showBatonsSheet: Bool = false
    var showPreFlightSheet: Bool = false
    var showHomeSwitcher: Bool = false
    var showGuestWelcomePack: Bool = false
    var showCustomizeOverview: Bool = false
    var showDoorbellSettings: Bool = false
    var showCareLogSheet: Bool = false
    var showWhoCanSeeMeSheet: Bool = false
    var showSeniorScheduleSheet: Bool = false
    var showHandoverSheet: Bool = false
    var showBedtimeQuietSheet: Bool = false
    var showTlsPinSheet: Bool = false
    var recentReceipts: [CommandReceipt] = []
    var tlsPins: [String: EnergyArbiterAndReliability.TlsCertPin] = [:]
    var explainEntityId: String? = nil
    var pendingDoubleDoseBaton: HouseholdLivingEngine.BatonStatus? = nil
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

    var stateTask: Task<Void, Never>?
    var configTask: Task<Void, Never>?
    var intercomTask: Task<Void, Never>?
    var habitTask: Task<Void, Never>?
    var incomingBannerTask: Task<Void, Never>?
    var incomingFamilyMsgTask: Task<Void, Never>?
    let familySessionStartMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    var seenFamilyMsgIds: Set<String> = []
    var idleAmbientTask: Task<Void, Never>?
    var climateOverrideTask: Task<Void, Never>?
    var careHomePollTask: Task<Void, Never>?
    var undoTask: Task<Void, Never>?
    var toastTask: Task<Void, Never>?
    var recencyHistoryFetched = false
    var threeDBootstrapped = false
    var lastHaBrainSyncSignature: String? = nil
    @ObservationIgnored var lastWidgetSyncAt: Date = .distantPast
    @ObservationIgnored var lastWidgetReloadAt: Date = .distantPast
    @ObservationIgnored var lastAccessUserId: String? = nil
    @ObservationIgnored var lastAccessIsAdmin: Bool = false
    @ObservationIgnored var lastAccessPolicies: [UserAccessPolicy] = []
    @ObservationIgnored var lastAccessRole: PersonRole? = nil
    @ObservationIgnored var doorbellChimeHydrated: Bool = false
    @ObservationIgnored var lastDoorbellChimeState: String? = nil
    @ObservationIgnored var geofenceInsideHome: Bool? = nil
    @ObservationIgnored var lastGeofenceExitNotifyAt: Date = .distantPast
    @ObservationIgnored var lastGeofenceEnterNotifyAt: Date = .distantPast
    @ObservationIgnored var geofenceCoordinator: HomeGeofenceCoordinator?

    static let isoDayFormatter: DateFormatter = {
        let fmt = DateFormatter()
        fmt.locale = Locale(identifier: "en_US_POSIX")
        fmt.dateFormat = "yyyy-MM-dd"
        return fmt
    }()

    static let themeKey = "house_console.theme_mode"
    static let tabOrderKey = "house_console.tab_order"
    static let overviewOrderKey = "house_console.overview_order"
    static let overviewHiddenKey = "house_console.overview_hidden"
    static let tabSortKey = "house_console.tab_sort_modes"
    static let keepAwakeKey = "house_console.keep_awake"
    static let ambientIdleKey = "house_console.ambient_idle_min"
    static let localAlarmsKey = "house_console.local_alarms.json"
    static let familyReadsKey = "house_console.family_chat_reads.json"
    static let predictiveLearningKey = "house_console.predictive_learning.json"

    init() {
        let secrets = KeychainSecretStore(accessGroup: HouseSharedGroup.keychainAccessGroup)
        let kv = UserDefaultsKeyValueStore(suiteName: HouseSharedGroup.suiteName)
        let tlsPinStore = TlsPinStore(store: SecretKeyValueStore(secrets: secrets, legacy: kv))
        let http = URLSessionHTTPTransport(tlsPinStore: tlsPinStore)
        let ws = URLSessionWebSocketTransport(tlsPinStore: tlsPinStore)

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
        self.tlsPinStore = tlsPinStore
        self.tlsPins = tlsPinStore.load()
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
        let hour = homeCalendar.component(.hour, from: Date())
        return WcTokens.resolve(
            mode: themeMode,
            sunEntity: haState.entities["sun.sun"],
            systemScheme: systemScheme,
            highContrast: useHighContrast,
            config: config,
            hour: hour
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

    func openFamilyChat(peerId: String? = nil, focusMessageId: String? = nil) {
        familyChatInitialPeerId = peerId; familyChatFocusMessageId = focusMessageId; showFamilyMessages = true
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
        if let data = try? JSONEncoder().encode(familyReadByThread), let str = String(data: data, encoding: .utf8) { defaults.set(str, forKey: Self.familyReadsKey) }
        rebuildDerivedCaches()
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

    func observeIncomingFamilyMessages(_ messages: [FamilyMessage]) {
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

    func rebuildDerivedCaches() {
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
        let visible = UserAccessControl.filterEntities(baseVisible, areaOf: haState.areaOf, policy: policy, config: config)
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

        let netSnap = NetworkDiscovery.discover(entities: visible)
        let energySnap = EnergySnapshot.from(config: config, entities: visible)
        let evList = VehicleDiscovery.discover(config: config, entities: visible, haDefaultIsF: haState.homeUnitSystem.isFahrenheit)
        let stormOut = LifeEventModesEngine.activeModes(config: config, nowMs: Int64(Date().timeIntervalSince1970 * 1000)).contains { $0.kind == LifeEventModesEngine.kindStormOutage }
        let latestUnread = FamilyMessaging.latestUnreadMessage(in: familyMessages, selfId: familySenderId, lastReadByThread: familyReadByThread, thisDeviceId: intercomAudio.deviceId, isTabletMode: UIDevice.current.userInterfaceIdiom == .pad)
        let attn = TabAttentionEngine.evaluate(
            config: config, entities: visible, mouldRisks: nextMould, unreadFamilyMessages: totalUnreadFamilyMessages,
            latestUnreadMessage: latestUnread, familySenderId: familySenderId,
            haBrainState: haState.haBrainState, internetOk: netSnap.internetOk, vehicles: evList,
            homeBatterySoc: energySnap.soc, homeBatteryPowerKw: energySnap.batteryKw,
            stormOutageActive: stormOut, dismissedIds: dismissedAttentionIds
        )
        let prunedDismissed = dismissedAttentionIds.intersection(attn.activeIds)
        if prunedDismissed != dismissedAttentionIds { dismissedAttentionIds = prunedDismissed }
        var badges: [ConsoleTab: Int] = [:]
        var byTab: [ConsoleTab: [TabAttentionItem]] = [:]
        var crit: Set<ConsoleTab> = []
        for tab in ConsoleTab.allCases {
            if let items = attn.byTabKey[tab.rawValue], !items.isEmpty { byTab[tab] = items; badges[tab] = items.count }
            if attn.criticalTabKeys.contains(tab.rawValue) { crit.insert(tab) }
        }
        if tabAttentionByTab != byTab { tabAttentionByTab = byTab }
        if criticalTabs != crit { criticalTabs = crit }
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
            case SpaceMigration.subviewRooms, SpaceMigration.subviewLights, SpaceMigration.subviewCovers, SpaceMigration.subviewClimate:
                roomsSubView = sub
            case SpaceMigration.subviewFamily, SpaceMigration.subviewCalendar:
                familySubView = sub
            case SpaceMigration.subviewSecurity, SpaceMigration.subviewHomeToday, SpaceMigration.subviewNetwork:
                securitySubView = sub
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

    func startObservers() {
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
                    if snap.isAdmin && self.useHaBrain {
                        let promises = self.config.entities.promises
                        let thermostats = self.config.entities.renter.virtualThermostats
                        let sig = "\(promises.hashValue):\(thermostats.hashValue)"
                        if self.lastHaBrainSyncSignature != sig {
                            self.lastHaBrainSyncSignature = sig
                            Task { [weak self] in
                                await self?.ha.syncHaBrainRules(promises: promises, thermostats: thermostats)
                            }
                        }
                    } else if !self.useHaBrain {
                        self.lastHaBrainSyncSignature = nil
                    }
                } else {
                    self.lastHaBrainSyncSignature = nil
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

    func refreshRecencyHistory() async {
        let ids = visibleEntities.values
            .filter { ["climate", "cover", "vacuum", "light"].contains($0.domain) }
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
        let sweepKv = UserDefaultsKeyValueStore(suiteName: HouseSharedGroup.suiteName)
        SignOutScopeManifest.sweep(store: sweepKv, appSupportDir: appSupportDir); SignOutScopeManifest.sweep(store: SecretKeyValueStore(secrets: secrets))
        tlsPins = [:]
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

    func recordTouch(_ entityId: String) {
        recencyStore.record(entityId)
        recencyTouches = recencyStore.touches
    }

}

import SwiftUI
import HouseCore

/// Overview home screen matching Android `Overview.kt` Tunet editorial aesthetic:
/// Date + greeting, presence & live glance pills, Quick Actions & Saved Moods, Pinned Favorites,
/// Active Right Now rooms, and Family Notes.
struct OverviewTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    @State private var showSaveMoodAlert = false
    @State private var newMoodName = ""
    @State private var editMode = false
    @State private var highlightsExpanded = true
    @State private var containerWidth: CGFloat = 0

    private var people: [Entity] {
        EntityResolver.people(entities: app.haState.entities)
    }

    private var batterySoc: Double? {
        app.config.entities.batterySoc.nilIfBlank
            .flatMap { app.visibleEntities[$0] }
            .flatMap { Double($0.state) }
    }

    private var loadWatts: Double? {
        app.config.entities.loadPower.nilIfBlank
            .flatMap { app.visibleEntities[$0] }
            .flatMap { e -> Double? in
                guard let v = Double(e.state) else { return nil }
                let unit = (e.str("unit_of_measurement") ?? "").lowercased()
                return unit == "kw" ? v * 1000.0 : v
            }
    }

    private var solarWatts: Double? {
        app.config.entities.pvPower.nilIfBlank
            .flatMap { app.visibleEntities[$0] }
            .flatMap { e -> Double? in
                guard let v = Double(e.state) else { return nil }
                let unit = (e.str("unit_of_measurement") ?? "").lowercased()
                return unit == "kw" ? v * 1000.0 : v
            }
    }

    private var pinnedEntities: [Entity] {
        app.config.entities.pinnedFavorites.compactMap { app.visibleEntities[$0] }
    }

    private var activeRooms: [AreaSummary] {
        app.areaSummaries.filter { $0.lightsOn > 0 || $0.climatesActive > 0 || $0.coversOpen > 0 }
    }

    var body: some View {
        @Bindable var bindableApp = app
        let rooms = activeRooms
        let highMould = app.visibleMouldRisks.filter { $0.severity == .high && !$0.alreadyMitigating }
        ScrollView {
            GeometryReader { geo in
                Color.clear.preference(key: OverviewWidthKey.self, value: geo.size.width)
            }
            .frame(height: 0)
            VStack(alignment: .leading, spacing: 18) {
                heroHeader
                if editMode && !app.forcedKidMode {
                    HStack(spacing: 10) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("EDITING OVERVIEW")
                                .font(WcFont.micro)
                                .foregroundStyle(t.accent)
                            Text("Move or hide cards inline")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                        Button {
                            app.showCustomizeOverview = true
                        } label: {
                            Label("All Cards", systemImage: "list.bullet")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.ink)
                                .padding(.horizontal, 11)
                                .padding(.vertical, 6)
                                .background(Capsule().fill(t.surface))
                        }
                        .buttonStyle(.plain)
                        Button {
                            withAnimation(HouseMotion.springTactile) { editMode = false }
                        } label: {
                            Text("Done")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(.white)
                                .padding(.horizontal, 13)
                                .padding(.vertical, 6)
                                .background(Capsule().fill(t.accent))
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(12)
                    .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.accent.opacity(0.10)))
                    .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.accent.opacity(0.38), lineWidth: 1))
                }
                if !app.forcedKidMode {
                    let brief = MorningWhisperEngine.evaluate(
                        config: app.config,
                        entities: app.visibleEntities,
                        areas: app.visibleAreas,
                        areaOf: app.haState.areaOf,
                        unitPrefs: app.unitPrefs
                    )
                    let nowHour = Calendar.current.component(.hour, from: Date())
                    let wallMoments = HouseholdDFeatures.activeWallMoments(
                        config: app.config,
                        entities: app.visibleEntities,
                        hourOfDay: nowHour
                    )
                    let lowBats = HouseholdDFeatures.scanLowBatteries(
                        entities: app.visibleEntities,
                        lowThreshold: app.config.entities.lowBatteryThresholdPct
                    )
                    if brief != nil || !lowBats.isEmpty {
                        WcCard(padding: 16, activeTint: t.amber) {
                            VStack(alignment: .leading, spacing: 8) {
                                Button {
                                    withAnimation(.easeOut(duration: 0.2)) { highlightsExpanded.toggle() }
                                } label: {
                                    HStack(spacing: 8) {
                                        Label(brief?.headline ?? "Today's Highlights", systemImage: "sunrise.fill")
                                            .font(WcFont.title)
                                            .foregroundStyle(t.ink)
                                        Spacer()
                                        Image(systemName: highlightsExpanded ? "chevron.up" : "chevron.down")
                                            .font(.system(size: 13, weight: .semibold))
                                            .foregroundStyle(t.inkMuted)
                                    }
                                }
                                .buttonStyle(.plain)
                                if highlightsExpanded {
                                    ForEach(brief?.bullets ?? [], id: \.self) { b in
                                        Text("• \(b)")
                                            .font(WcFont.bodySm)
                                            .foregroundStyle(t.inkMuted)
                                    }
                                    if !lowBats.isEmpty {
                                        Text("• \(lowBats.count) device battery\(lowBats.count == 1 ? "" : "s") low (lowest: \(lowBats.first?.name ?? "") \(lowBats.first?.percent ?? 0)%)")
                                            .font(WcFont.bodySm)
                                            .foregroundStyle(t.amber)
                                    }
                                }
                            }
                        }
                    }
                    if !wallMoments.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 10) {
                                ForEach(wallMoments) { moment in
                                    WcCard(padding: 12, cornerRadius: 16, activeTint: t.accent2) {
                                        HStack(spacing: 10) {
                                            Image(systemName: moment.symbol)
                                                .font(.system(size: 16, weight: .semibold))
                                                .foregroundStyle(t.accent2)
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(moment.title).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                                Text(moment.subtitle).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if app.isVacationActive {
                    vacationModeBanner
                }
                if !app.safetyPlugAlerts.isEmpty {
                    RenterSafetyAlertBanner(alerts: app.safetyPlugAlerts)
                }
                if !app.forcedKidMode {
                    FirstWeekChecklistCardView()
                }
                if containerWidth >= 760 {
                    LazyVGrid(columns: [GridItem(.flexible(), spacing: 14, alignment: .top), GridItem(.flexible(), spacing: 14, alignment: .top)], spacing: 14) {
                        ForEach(Array(app.visibleOverviewCards.enumerated()), id: \.element) { idx, card in
                            editableOverviewWrapper(card, index: idx, total: app.visibleOverviewCards.count) { overviewCardView(card, rooms: rooms, highMould: highMould) }
                        }
                    }
                } else {
                    ForEach(Array(app.visibleOverviewCards.enumerated()), id: \.element) { idx, card in
                        editableOverviewWrapper(card, index: idx, total: app.visibleOverviewCards.count) { overviewCardView(card, rooms: rooms, highMould: highMould) }
                    }
                }
                if !app.forcedKidMode {
                    HStack {
                        Spacer()
                        Button {
                            Haptics.light()
                            if editMode {
                                app.showCustomizeOverview = true
                            } else {
                                withAnimation(HouseMotion.springTactile) { editMode = true }
                            }
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "slider.horizontal.3")
                                    .font(.system(size: 13, weight: .semibold))
                                Text(editMode ? "Show / Hide Hidden Cards" : "Edit Overview Layout")
                                    .font(WcFont.bodySmSemi)
                            }
                            .foregroundStyle(t.inkMuted)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 9)
                            .background(Capsule().fill(t.surface))
                            .overlay(Capsule().strokeBorder(t.border, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                        Spacer()
                    }
                    .padding(.top, 4)
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 110)
        }
        .sheet(isPresented: $bindableApp.showCustomizeOverview) {
            OverviewCustomizeSheet()
                .environment(app)
                .environment(\.wcTokens, t)
        }
        .sheet(isPresented: $bindableApp.showBedtimeQuietSheet) {
            BedtimeQuietCheckSheet()
                .environment(app)
                .environment(\.wcTokens, t)
        }
        .onPreferenceChange(OverviewWidthKey.self) { w in
            if w > 0 { containerWidth = w }
        }
        .onAppear {
            app.refreshFridgeShoppingItems()
        }
        .alert("Save Current Mood", isPresented: $showSaveMoodAlert) {
            TextField("Mood name (e.g. Movie Night)", text: $newMoodName)
            Button("Save") {
                app.captureMood(name: newMoodName)
                newMoodName = ""
            }
            Button("Cancel", role: .cancel) {
                newMoodName = ""
            }
        } message: {
            Text("Captures currently active lights, blinds, switches, and fans so you can recall them in one tap.")
        }
    }

    @ViewBuilder
    private func editableOverviewWrapper<C: View>(
        _ card: OverviewCardId,
        index: Int,
        total: Int,
        @ViewBuilder content: () -> C
    ) -> some View {
        if !editMode {
            content()
        } else {
            VStack(spacing: 6) {
                HStack(spacing: 8) {
                    Text(card.rawValue)
                        .font(WcFont.micro)
                        .foregroundStyle(t.ink)
                        .lineLimit(1)
                    Spacer()
                    Button {
                        let visible = app.visibleOverviewCards
                        if index > 0, let fromIdx = app.overviewOrder.firstIndex(of: card),
                           let toIdx = app.overviewOrder.firstIndex(of: visible[index - 1]) {
                            app.moveOverviewCard(from: IndexSet(integer: fromIdx), to: toIdx)
                        }
                    } label: {
                        Image(systemName: "arrow.up")
                            .font(.system(size: 11, weight: .bold))
                            .frame(width: 24, height: 24)
                            .background(RoundedRectangle(cornerRadius: 7).fill(t.surface))
                    }
                    .buttonStyle(.plain)
                    .disabled(index == 0)

                    Button {
                        let visible = app.visibleOverviewCards
                        if index + 1 < total, let fromIdx = app.overviewOrder.firstIndex(of: card),
                           let toIdx = app.overviewOrder.firstIndex(of: visible[index + 1]) {
                            app.moveOverviewCard(from: IndexSet(integer: fromIdx), to: toIdx + 1)
                        }
                    } label: {
                        Image(systemName: "arrow.down")
                            .font(.system(size: 11, weight: .bold))
                            .frame(width: 24, height: 24)
                            .background(RoundedRectangle(cornerRadius: 7).fill(t.surface))
                    }
                    .buttonStyle(.plain)
                    .disabled(index + 1 >= total)

                    Button {
                        app.setOverviewCardVisible(card, visible: false)
                    } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 11, weight: .bold))
                            .foregroundStyle(t.alert)
                            .frame(width: 24, height: 24)
                            .background(Circle().fill(t.alert.opacity(0.14)))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))

                content()
            }
            .padding(6)
            .overlay(
                RoundedRectangle(cornerRadius: 24, style: .continuous)
                    .strokeBorder(t.accent.opacity(0.45), lineWidth: 1.5)
            )
        }
    }

    @ViewBuilder
    private func overviewCardView(
        _ card: OverviewCardId,
        rooms: [AreaSummary],
        highMould: [ClimateIntelligence.RoomMouldRisk]
    ) -> some View {
        switch card {
        case .predictiveActions:
            if !app.isVacationActive && !app.forcedKidMode && !app.predictedActions.isEmpty {
                PredictiveActionBarView(actions: app.predictedActions)
            }
        case .lifeModes:
            if !app.forcedKidMode && app.activeAccessPolicy == nil {
                LifeEventModesCardView()
            }
        case .fridgeBoard:
            if !app.forcedKidMode {
                KitchenFridgeBoardCardView()
            }
        case .careHome:
            if !app.careHomeGlances.isEmpty && !app.forcedKidMode {
                CareHomeGlanceStrip(glances: app.careHomeGlances)
            }
        case .petGuardian:
            if let pet = app.petGuardianStatus, (pet.armed || pet.alertState != .safe) {
                PetGuardianCard(status: pet)
            }
        case .kidRoutines:
            ForEach(app.activeKidRoutines) { routine in
                KidRoutineCard(status: routine)
            }
        case .passTheBaton:
            if !app.batonStatuses.isEmpty {
                PassTheBatonCard(statuses: app.batonStatuses)
            }
        case .sharedAppliances:
            if !app.sharedApplianceSlots.isEmpty {
                SharedApplianceQueueCard(slots: app.sharedApplianceSlots)
            }
        case .mouldWatch:
            if !highMould.isEmpty {
                MouldRiskStripCard(risks: Array(highMould.prefix(2)))
            }
        case .house3D:
            EmptyView()
        case .quickActions:
            quickActionsSection
        case .savedMoods:
            if !app.config.entities.savedScenes.isEmpty {
                savedMoodsSection
            }
        case .pinnedFavorites:
            pinnedFavoritesSection
        case .activeRooms:
            if !rooms.isEmpty {
                activeRoomsSection(rooms)
            }
        case .familyNotes:
            if !app.config.entities.familyNotes.isEmpty {
                familyNotesSection
            }
        case .exploreHome:
            homeSnapshotGrid
        }
    }

    // MARK: - Editorial Hero & Glance Strip

    private var heroHeader: some View {
        let now = Date()
        let hour = app.homeCalendar.component(.hour, from: now)
        let greeting = EntityResolver.greetingText(config: app.config, entities: app.visibleEntities)
            ?? DomainHelpers.greetingForHour(hour)

        return VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Button {
                    Haptics.selection()
                    app.navigateToSpaceKey("calendar")
                } label: {
                    Text(now, format: .dateTime.weekday(.wide).day().month(.wide))
                        .font(WcFont.regular(20))
                        .foregroundStyle(t.ink)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                }
                .buttonStyle(.plain)
                Spacer(minLength: 4)
                if let cond = app.currentWeatherCondition {
                    let lbl = DomainHelpers.weatherLabel(cond)
                    if !lbl.isBlank && lbl != "—" {
                        Text(lbl)
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(1)
                    }
                }
                if !app.forcedKidMode {
                    Button {
                        Haptics.light()
                        withAnimation(HouseMotion.springTactile) {
                            editMode.toggle()
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: editMode ? "checkmark" : "slider.horizontal.3")
                                .font(.system(size: 12, weight: .semibold))
                            Text(editMode ? "Done" : "Edit")
                                .font(WcFont.micro)
                        }
                        .foregroundStyle(editMode ? .white : t.inkMuted)
                        .padding(.horizontal, 9)
                        .padding(.vertical, 6)
                        .background(Capsule().fill(editMode ? t.accent : t.surface))
                        .overlay(Capsule().strokeBorder(t.border, lineWidth: editMode ? 0 : 1))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Edit Overview layout")
                }
            }

            // Presence & live status glance strip
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(people) { person in
                        personGlancePill(person)
                    }

                    if !people.isEmpty {
                        let unread = app.totalUnreadFamilyMessages
                        glancePill(
                            symbol: "bubble.left.and.bubble.right.fill",
                            tint: Color(hex: 0x6366F1),
                            title: unread > 0 ? "\(unread) unread" : "Family Chat",
                            sub: "MESSAGES"
                        ) {
                            app.openFamilyChat(peerId: nil)
                        }
                    }

                    glancePill(
                        symbol: "lightbulb.fill",
                        tint: app.lightsOnCount > 0 ? t.amber : t.inkMuted,
                        title: app.lightsOnCount == 0 ? "All off" : "\(app.lightsOnCount) on",
                        sub: "LIGHTS"
                    ) {
                        app.navigateToSpaceKey("lights")
                    }

                    let activeClimates = app.houseClimates.filter { $0.available && $0.state != "off" }.count
                    if !app.houseClimates.isEmpty {
                        glancePill(
                            symbol: "snowflake",
                            tint: activeClimates > 0 ? WcTokens.skyHex : t.inkMuted,
                            title: activeClimates == 0 ? "Off" : "\(activeClimates) active",
                            sub: "CLIMATE"
                        ) {
                            app.navigateToSpaceKey("climate")
                        }
                    }

                    if let soc = batterySoc {
                        let loadPrefix = loadWatts.map { String(format: "%.1f kW · ", $0 / 1000.0) } ?? ""
                        glancePill(
                            symbol: "bolt.fill",
                            tint: t.accent2,
                            title: "\(loadPrefix)\(Int(soc.rounded()))%",
                            sub: loadPrefix.isEmpty ? "BATTERY" : "HOUSE · BATTERY"
                        ) {
                            app.activeTab = .energy
                        }
                    } else if let solar = solarWatts {
                        glancePill(
                            symbol: "sun.max.fill",
                            tint: t.amber,
                            title: String(format: "%.1f kW", solar / 1000.0),
                            sub: "SOLAR"
                        ) {
                            app.activeTab = .energy
                        }
                    }

                    if let lock = EntityResolver.primaryLock(config: app.config, entities: app.visibleEntities) {
                        let locked = lock.state == "locked"
                        glancePill(
                            symbol: locked ? "lock.fill" : "lock.open.fill",
                            tint: locked ? t.accent2 : t.alert,
                            title: locked ? "Locked" : "Unlocked",
                            sub: "LOCK"
                        ) {
                            app.activeTab = .security
                        }
                    }

                    ForEach(app.activeApplianceCycles) { cycle in
                        glancePill(
                            symbol: cycle.symbol,
                            tint: cycle.isWarmAccent ? t.amber : WcTokens.skyHex,
                            title: cycle.status,
                            sub: cycle.name
                        ) {
                            app.activeTab = .devices
                        }
                    }

                    if !app.forcedKidMode && app.activeAccessPolicy == nil {
                        glancePill(
                            symbol: "checkmark.shield.fill",
                            tint: WcTokens.skyHex,
                            title: "Leaving",
                            sub: "PRE-FLIGHT"
                        ) {
                            app.showPreFlightSheet = true
                        }
                    }

                    if !app.forcedKidMode && app.config.savedHomes.count > 1 {
                        glancePill(
                            symbol: "house.and.flag.fill",
                            tint: t.accent,
                            title: "\(app.config.savedHomes.count) homes",
                            sub: "SWITCHER"
                        ) {
                            app.showHomeSwitcher = true
                        }
                    }

                    if !app.forcedKidMode && app.config.entities.guestStay.enabled {
                        glancePill(
                            symbol: "qrcode",
                            tint: t.accent2,
                            title: "Welcome",
                            sub: "GUEST STAY"
                        ) {
                            app.showGuestWelcomePack = true
                        }
                    }
                }
            }

            Text(greeting)
                .font(WcFont.body)
                .foregroundStyle(t.inkMuted)
                .padding(.top, 2)
        }
    }

    private func personGlancePill(_ person: Entity) -> some View {
        let isHome = person.state == "home"
        let first = person.name.split(separator: " ").first.map(String.init) ?? person.name
        let stateLabel: String = {
            switch person.state {
            case "home": return "HOME"
            case "not_home": return "AWAY"
            default: return person.state.uppercased()
            }
        }()

        let isSelf = person.id.caseInsensitiveCompare(app.familySenderId) == .orderedSame
        let dmKey = FamilyMessaging.threadKey(app.familySenderId, person.id)
        let dmUnread = isSelf ? 0 : FamilyMessaging.unreadCount(
            in: app.familyMessages,
            selfId: app.familySenderId,
            peerId: person.id,
            lastReadMs: app.familyReadByThread[dmKey] ?? 0,
            thisDeviceId: app.intercomAudio.deviceId,
            isTabletMode: UIDevice.current.userInterfaceIdiom == .pad
        )

        return Button {
            Haptics.selection()
            app.openFamilyChat(peerId: isSelf ? nil : person.id)
        } label: {
            HStack(spacing: 8) {
                ZStack {
                    Circle()
                        .fill(isHome ? t.accent2.opacity(0.18) : t.sunken)
                        .frame(width: 26, height: 26)
                    Text(String(first.prefix(1)).uppercased())
                        .font(WcFont.bold(11))
                        .foregroundStyle(isHome ? t.accent2 : t.inkMuted)
                }
                VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 4) {
                        Text(first)
                            .font(WcFont.semiBold(12))
                            .foregroundStyle(t.ink)
                        if dmUnread > 0 {
                            Text("\(dmUnread)")
                                .font(.system(size: 9, weight: .bold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(Capsule().fill(Color(hex: 0x6366F1)))
                        }
                    }
                    HStack(spacing: 4) {
                        Circle()
                            .fill(isHome ? WcTokens.greenHex : t.inkDim)
                            .frame(width: 5, height: 5)
                        Text(stateLabel)
                            .font(WcFont.bold(9))
                            .tracking(0.6)
                            .foregroundStyle(isHome ? WcTokens.greenHex : t.inkDim)
                    }
                }
            }
            .padding(.leading, 6)
            .padding(.trailing, 12)
            .padding(.vertical, 6)
            .background(Capsule().fill(t.surface))
            .overlay(Capsule().strokeBorder(dmUnread > 0 ? Color(hex: 0x6366F1).opacity(0.6) : t.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func glancePill(
        symbol: String,
        tint: Color,
        title: String,
        sub: String,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            Haptics.selection()
            action()
        } label: {
            HStack(spacing: 8) {
                ZStack {
                    Circle()
                        .fill(tint.opacity(0.16))
                        .frame(width: 26, height: 26)
                    Image(systemName: symbol)
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(tint)
                }
                VStack(alignment: .leading, spacing: 1) {
                    Text(title)
                        .font(WcFont.semiBold(12))
                        .foregroundStyle(t.ink)
                        .lineLimit(1)
                    Text(sub)
                        .font(WcFont.bold(9))
                        .tracking(0.6)
                        .foregroundStyle(t.inkDim)
                        .lineLimit(1)
                }
            }
            .padding(.leading, 6)
            .padding(.trailing, 12)
            .padding(.vertical, 6)
            .background(Capsule().fill(t.surface))
            .overlay(Capsule().strokeBorder(t.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    // MARK: - Quick Actions

    private var quickActionsSection: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Quick Actions") {
                    Button {
                        Haptics.light()
                        showSaveMoodAlert = true
                    } label: {
                        Label("Save Mood", systemImage: "plus")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.accent)
                    }
                    .buttonStyle(.plain)
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    WcChip(
                        app.lightsOnCount > 0 ? "All Lights Off (\(app.lightsOnCount))" : "Lights All Off",
                        symbol: "lightbulb.slash.fill",
                        active: app.lightsOnCount > 0,
                        activeColor: t.amber
                    ) {
                        app.turnOffAllLights()
                    }
                    .disabled(app.lightsOnCount == 0)
                    .opacity(app.lightsOnCount == 0 ? 0.55 : 1.0)

                    WcChip("Goodnight", symbol: "moon.stars.fill") {
                        app.runGoodnight()
                    }

                    if !app.isRestrictedSession && !app.forcedKidMode {
                        WcChip("House Tuck-In", symbol: "bed.double.fill", activeColor: t.amber) {
                            let tuck = CircadianTuckInEngine.buildTuckInPlan(
                                config: app.config,
                                entities: app.visibleEntities,
                                areas: app.visibleAreas,
                                areaOf: app.haState.areaOf
                            )
                            if !tuck.calls.isEmpty {
                                Haptics.medium()
                                Task { await app.ha.executeServiceCalls(tuck.calls) }
                            }
                        }
                    }

                    WcChip("Leave Home", symbol: "figure.walk.departure") {
                        app.runLeaveHome()
                    }

                    if !app.houseCovers.isEmpty {
                        let anyOpen = app.houseCovers.contains { $0.state == "open" || $0.state == "opening" }
                        WcChip(
                            anyOpen ? "Close Blinds" : "Open Blinds",
                            symbol: anyOpen ? "blinds.horizontal.closed" : "blinds.horizontal.open"
                        ) {
                            app.setAllCovers(open: !anyOpen)
                        }
                    }
                }
            }
        }
    }

    // MARK: - Saved Moods

    private var savedMoodsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            WcSectionHeader("Saved Moods")
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(app.config.entities.savedScenes) { scene in
                        Button {
                            app.applySavedScene(scene)
                        } label: {
                            HStack(spacing: 8) {
                                Image(systemName: "sparkles")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundStyle(t.amber)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(scene.name)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                    Text("\(scene.states.count) entities")
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.inkDim)
                                }
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 10)
                            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.surface))
                            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                        .contextMenu {
                            Button(role: .destructive) {
                                app.deleteSavedScene(scene.id)
                            } label: {
                                Label("Delete Mood", systemImage: "trash")
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Pinned Favorites

    private var pinnedFavoritesSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            WcSectionHeader("Pinned Favorites") {
                Button {
                    Haptics.light()
                    app.showQuickSearch = true
                } label: {
                    Label("Pin Entity", systemImage: "star")
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.accent)
                }
                .buttonStyle(.plain)
            }

            if pinnedEntities.isEmpty {
                WcCard(padding: 16) {
                    HStack(spacing: 12) {
                        Image(systemName: "star.circle.fill")
                            .font(.system(size: 22))
                            .foregroundStyle(t.inkDim)
                        Text("Tap the star in Quick Search to pin your most-used lights, switches, or scenes here.")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }
                }
            } else {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 155, maximum: 260), spacing: 10)], spacing: 10) {
                    ForEach(pinnedEntities) { entity in
                        favoriteTile(entity)
                    }
                }
            }
        }
    }

    private func favoriteTile(_ entity: Entity) -> some View {
        let active = entity.isOn || (entity.domain == "climate" && entity.state != "off") || entity.state == "open"
        return Button {
            app.toggleEntity(entity)
        } label: {
            WcCard(padding: 14, cornerRadius: 20, activeTint: active ? t.amber : nil) {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Image(systemName: iconForEntity(entity))
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(active ? t.amber : t.inkMuted)
                        Spacer()
                        Circle()
                            .fill(active ? t.amber : t.inkDim.opacity(0.35))
                            .frame(width: 8, height: 8)
                    }
                    Text(entity.name)
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.ink)
                        .lineLimit(2)
                    Text(entity.state.replacingOccurrences(of: "_", with: " ").capitalized)
                        .font(WcFont.micro)
                        .foregroundStyle(active ? t.amber : t.inkMuted)
                }
            }
        }
        .buttonStyle(.plain)
        .contextMenu {
            Button {
                app.explainEntityId = entity.id
            } label: {
                Label("Why did this happen?", systemImage: "questionmark.circle")
            }
            Button(role: .destructive) {
                app.togglePinnedFavorite(entity.id)
            } label: {
                Label("Unpin Favorite", systemImage: "star.slash")
            }
        }
    }

    // MARK: - Active Rooms

    private func activeRoomsSection(_ rooms: [AreaSummary]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            WcSectionHeader("Active Right Now") {
                Button("All Areas") {
                    Haptics.selection()
                    app.activeTab = .areas
                }
                .font(WcFont.bodySmSemi)
                .foregroundStyle(t.accent)
            }

            LazyVGrid(columns: [GridItem(.adaptive(minimum: 165, maximum: 280), spacing: 10)], spacing: 10) {
                ForEach(rooms) { summary in
                    AreaSummaryCard(summary: summary) {
                        app.focusedAreaId = summary.area.id
                        app.activeTab = .areas
                    } onToggleLights: {
                        app.setRoomLights(
                            roomName: summary.area.name,
                            lightIds: summary.lightIds,
                            turnOn: summary.lightsOn == 0
                        )
                    }
                }
            }
        }
    }

    private var vacationModeBanner: some View {
        let vacEntity = EntityResolver.vacationModeEntity(config: app.config, entities: app.visibleEntities)
        let title = vacEntity?.name ?? "Vacation Mode"
        return WcCard(padding: 14, activeTint: WcTokens.skyHex) {
            HStack(spacing: 12) {
                Image(systemName: "airplane.departure")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(WcTokens.skyHex)
                    .frame(width: 36, height: 36)
                    .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(WcTokens.skyHex.opacity(0.14)))
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(WcFont.bodyMedium)
                        .foregroundStyle(t.ink)
                    Text("Presence simulation active · Predictive nudges paused")
                        .font(WcFont.micro)
                        .foregroundStyle(t.inkMuted)
                }
                Spacer(minLength: 6)
                if let vacEntity, ["input_boolean", "switch"].contains(vacEntity.domain), vacEntity.isOn, !app.forcedKidMode {
                    WcChip("Turn Off", symbol: "power") {
                        app.turnOffEntity(vacEntity.id)
                    }
                    .fixedSize(horizontal: true, vertical: false)
                }
            }
        }
    }

    // MARK: - Family Notes

    private var familyNotesSection: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Family Notes")
                ForEach(app.config.entities.familyNotes.prefix(4)) { note in
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: "note.text")
                            .font(.system(size: 13))
                            .foregroundStyle(t.inkMuted)
                            .padding(.top, 2)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(note.text)
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.ink)
                            if !note.author.isEmpty {
                                Text(note.author)
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkDim)
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Home Snapshot Grid

    private var homeSnapshotGrid: some View {
        VStack(alignment: .leading, spacing: 10) {
            WcSectionHeader("Explore Home")
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 155, maximum: 240), spacing: 10)], spacing: 10) {
                snapshotTile(
                    tab: .areas,
                    value: "\(app.areaSummaries.count)",
                    subtitle: "Rooms & floors",
                    tint: t.accent
                )
                snapshotTile(
                    tab: .areas,
                    subViewKey: "lights",
                    value: "\(app.lightsOnCount)/\(app.allIndividualLights.count)",
                    subtitle: "Lights on",
                    tint: app.lightsOnCount > 0 ? t.amber : t.inkMuted
                )
                snapshotTile(
                    tab: .areas,
                    subViewKey: "climate",
                    symbol: "snowflake",
                    value: app.indoorAverageTempC.map {
                        HouseUnits.formatCanonicalTempC($0, prefs: app.unitPrefs, decimals: app.unitPrefs.isFahrenheit ? 0 : 1, includeUnit: false)
                    } ?? "\(app.houseClimates.count)",
                    subtitle: app.indoorAverageTemp != nil ? "Indoor average" : "Climate zones",
                    tint: WcTokens.skyHex
                )
                snapshotTile(
                    tab: .areas,
                    subViewKey: "covers",
                    value: "\(app.houseCovers.filter { $0.state == "open" || $0.state == "opening" }.count)/\(app.houseCovers.count)",
                    subtitle: "Blinds open",
                    tint: t.accent2
                )
            }
        }
    }

    private func snapshotTile(tab: ConsoleTab, subViewKey: String? = nil, symbol: String? = nil, value: String, subtitle: String, tint: Color) -> some View {
        Button {
            Haptics.selection()
            if let subViewKey {
                app.navigateToSpaceKey(subViewKey)
            } else {
                app.focusedAreaId = nil
                app.activeTab = tab
            }
        } label: {
            WcCard(padding: 16, cornerRadius: 20) {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                    Image(systemName: symbol ?? tab.symbolName).font(.system(size: 16, weight: .semibold)).foregroundStyle(tint)
                    Spacer()
                    Image(systemName: "chevron.right").font(.system(size: 11, weight: .semibold)).foregroundStyle(t.inkDim)
                }
                Text(value).font(WcFont.headlineSm).foregroundStyle(t.ink).lineLimit(1).minimumScaleFactor(0.8)
                Text(subtitle).font(WcFont.bodySm).foregroundStyle(t.inkMuted).lineLimit(1)
                }
            }
        }
        .buttonStyle(.plain)
    }

    private func iconForEntity(_ entity: Entity) -> String {
        switch entity.domain {
        case "light": return entity.isOn ? "lightbulb.fill" : "lightbulb"; case "climate": return "thermometer.medium"
        case "cover": return entity.state == "open" ? "blinds.horizontal.open" : "blinds.horizontal.closed"; case "fan": return "fan.fill"
        case "lock": return entity.state == "locked" ? "lock.fill" : "lock.open.fill"; case "scene", "script": return "sparkles"; default: return "power"
        }
    }
}
private struct OverviewWidthKey: PreferenceKey { static let defaultValue: CGFloat = 0; static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() } }

import SwiftUI
import MapKit
import HouseCore

/// Dedicated Family Locator, Places, Tracked Tags & Family Chat launcher matching Android `FamilyTab.kt`.
struct FamilyTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.openURL) private var openURL

    @State private var cameraPos: MapCameraPosition = .automatic
    @State private var showHybridMap = false
    @State private var showPlacesOnMap = true
    @State private var bleRadarTargetName: String? = nil

    var body: some View {
        let fl = app.config.entities.familyLocator
        let places = FamilyLocatorEngine.collectPlaces(entities: app.haState.entities, config: fl)
        let members = FamilyLocatorEngine.buildFamilyMembers(config: app.config, entities: app.haState.entities)
        let tags = FamilyLocatorEngine.resolveTags(config: app.config, entities: app.haState.entities)
        let hideGps = app.shouldHideExactGps
        let selfPersonId = FamilyLocatorEngine.resolveSelfMemberId(
            haUserId: app.haState.currentUser?.id,
            haUserName: app.haState.currentUser?.name,
            entities: app.haState.entities
        )
        let homeCount = members.filter(\.inHomeZone).count
        let awayCount = members.filter { !$0.inHomeZone && $0.motionState != .paused }.count

        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                summaryHeaderCard(
                    memberCount: members.count,
                    homeCount: homeCount,
                    awayCount: awayCount,
                    hideGps: hideGps,
                    selfPersonId: selfPersonId
                )

                if !hideGps && (!places.isEmpty || members.contains { $0.lat != nil }) {
                    mapCard(places: places, members: members, tags: tags)
                }

                if members.isEmpty {
                    EmptyStateCard(
                        symbol: "person.2.fill",
                        title: "No family members found",
                        message: "Add person entities or mobile companion app trackers in Home Assistant to see live location, battery, and motion status."
                    )
                } else {
                    VStack(alignment: .leading, spacing: 10) {
                        WcSectionHeader("Family Roster", subtitle: "\(members.count) members")
                        ForEach(members) { member in
                            memberCard(
                                member,
                                hideGps: hideGps,
                                canControlPause: app.haState.isAdmin || (member.personId == selfPersonId && UserAccessControl.canPauseLocation(isAdmin: app.haState.isAdmin, personRole: app.selfPersonRole, hasActiveRestriction: app.isRestrictedSession, isGuest: app.isGuestSession))
                            )
                        }
                    }
                }

                if !places.isEmpty {
                    placesCard(places)
                }

                if !tags.isEmpty {
                    tagsCard(tags, hideGps: hideGps)
                }
            }
            .padding(16)
            .frame(maxWidth: 980)
            .frame(maxWidth: .infinity)
        }
        .sheet(isPresented: Binding(
            get: { bleRadarTargetName != nil },
            set: { if !$0 { bleRadarTargetName = nil } }
        )) {
            BleProximitySheet(initialTargetName: bleRadarTargetName ?? "")
                .environment(app)
                .environment(\.wcTokens, t)
        }
    }

    // MARK: - Header & Family Chat Entry

    @ViewBuilder
    private func summaryHeaderCard(memberCount: Int, homeCount: Int, awayCount: Int, hideGps: Bool, selfPersonId: String?) -> some View {
        let unread = app.totalUnreadFamilyMessages
        let privacy = HouseholdDFeatures.buildPrivacySummary(
            config: app.config,
            entities: app.haState.entities,
            selfPersonId: selfPersonId
        )
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Family Locator", subtitle: hideGps ? "Exact GPS hidden for this account" : "\(homeCount) home · \(awayCount) away") {
                    Button {
                        Haptics.light()
                        app.openFamilyChat()
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "bubble.left.and.bubble.right.fill")
                                .font(.system(size: 13, weight: .semibold))
                            Text(unread > 0 ? "Messages (\(unread))" : "Messages")
                                .font(WcFont.bodySmSemi)
                        }
                        .foregroundStyle(.white)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(Capsule().fill(unread > 0 ? t.accent2 : t.accent))
                    }
                    .buttonStyle(.plain)
                }

                if memberCount > 0 {
                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        StatusBadge(text: "\(homeCount) AT HOME", color: t.accent2)
                        if awayCount > 0 {
                            StatusBadge(text: "\(awayCount) AWAY", color: t.amber)
                        }
                        if hideGps {
                            StatusBadge(text: "ZONE ONLY PRIVACY", color: t.inkMuted)
                        }
                        if privacy.isLocationPaused {
                            StatusBadge(text: "SHARING PAUSED", color: t.amber)
                        }
                        WcChip("Who Can See Me", symbol: "eye.circle") {
                            app.showWhoCanSeeMeSheet = true
                        }
                        WcChip("BLE Radar", symbol: "dot.radiowaves.left.and.right") {
                            bleRadarTargetName = ""
                        }
                    }
                }
            }
        }
    }

    // MARK: - Live MapKit Stage

    @ViewBuilder
    private func mapCard(places: [ResolvedPlace], members: [FamilyMemberStatus], tags: [TrackedTagStatus]) -> some View {
        WcCard(padding: 14) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text("LIVE MAP")
                        .font(WcFont.label)
                        .tracking(1.0)
                        .foregroundStyle(t.inkMuted)
                    Spacer()
                    WcFlowLayout(spacing: 6, lineSpacing: 6) {
                        WcChip("Fit All", symbol: "arrow.up.left.and.arrow.down.right") {
                            withAnimation(.easeInOut(duration: 0.35)) {
                                cameraPos = .automatic
                            }
                        }
                        if let home = places.first(where: { $0.id == "zone.home" }) {
                            WcChip("Home", symbol: "house.fill") {
                                withAnimation(.easeInOut(duration: 0.35)) {
                                    cameraPos = .region(MKCoordinateRegion(
                                        center: CLLocationCoordinate2D(latitude: home.lat, longitude: home.lon),
                                        latitudinalMeters: 900,
                                        longitudinalMeters: 900
                                    ))
                                }
                            }
                        }
                        WcChip(showHybridMap ? "Standard" : "Satellite", symbol: "map") {
                            showHybridMap.toggle()
                        }
                    }
                }

                Map(position: $cameraPos) {
                    if showPlacesOnMap {
                        ForEach(places) { place in
                            MapCircle(
                                center: CLLocationCoordinate2D(latitude: place.lat, longitude: place.lon),
                                radius: place.radiusMeters
                            )
                            .foregroundStyle((place.id == "zone.home" ? Color.green : Color.blue).opacity(0.14))
                            .stroke(place.id == "zone.home" ? Color.green : Color.blue, lineWidth: 1.5)
                        }
                    }

                    ForEach(members.filter { $0.lat != nil && $0.lon != nil }) { m in
                        Annotation(m.name, coordinate: CLLocationCoordinate2D(latitude: m.lat ?? 0, longitude: m.lon ?? 0)) {
                            VStack(spacing: 2) {
                                ZStack {
                                    Circle()
                                        .fill(colorFromHex(m.accentHex))
                                        .frame(width: 34, height: 34)
                                    Text(m.initials)
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundStyle(.white)
                                }
                                .overlay(Circle().strokeBorder(.white, lineWidth: 2))
                                .shadow(radius: 3)
                            }
                        }
                    }

                    ForEach(tags.filter { $0.lat != nil && $0.lon != nil }) { tag in
                        Annotation(tag.name, coordinate: CLLocationCoordinate2D(latitude: tag.lat ?? 0, longitude: tag.lon ?? 0)) {
                            ZStack {
                                Circle().fill(t.amber).frame(width: 24, height: 24)
                                Image(systemName: "tag.fill")
                                    .font(.system(size: 11, weight: .bold))
                                    .foregroundStyle(.white)
                            }
                        }
                    }
                }
                .mapStyle(showHybridMap ? .hybrid : .standard(elevation: .realistic))
                .frame(height: 290)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            }
        }
    }

    // MARK: - Member Cards

    @ViewBuilder
    private func memberCard(_ m: FamilyMemberStatus, hideGps: Bool, canControlPause: Bool) -> some View {
        let accent = colorFromHex(m.accentHex)
        let motionPill: (String, Color) = {
            switch m.motionState {
            case .driving:
                let spd = m.speedKmh.map { HouseUnits.formatSpeedKmh($0, imperial: app.unitPrefs.isImperialDistance) } ?? ""
                return (spd.isEmpty ? "DRIVING" : "DRIVING · \(spd)", t.accent)
            case .walking:
                return ("WALKING", t.accent2)
            case .paused:
                return ("PAUSED", t.inkMuted)
            case .phoneDead:
                return ("PHONE LOW/OFF", t.alert)
            case .noSignal:
                return ("NO SIGNAL", t.amber)
            case .stationary:
                return (m.inHomeZone ? "HOME" : (m.placeName?.uppercased() ?? "STATIONARY"), m.inHomeZone ? t.accent2 : t.amber)
            }
        }()

        WcCard(padding: 16, activeTint: m.healthIssue != nil ? t.alert : (m.motionState == .driving ? t.accent : nil)) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 12) {
                    ZStack {
                        Circle()
                            .fill(accent.opacity(0.22))
                            .frame(width: 44, height: 44)
                        Text(m.initials)
                            .font(WcFont.headlineSm)
                            .foregroundStyle(accent)
                    }

                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 6) {
                            Text(m.name)
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            StatusBadge(text: motionPill.0, color: motionPill.1)
                        }

                        let placeDesc: String = {
                            if m.isPaused {
                                return "Location sharing paused"
                            }
                            if let place = m.placeName {
                                if !hideGps, let distKm = m.straightDistanceHomeKm, !m.inHomeZone {
                                    let d = HouseUnits.formatDistanceKm(distKm, imperial: app.unitPrefs.isImperialDistance, decimals: 1)
                                    return "\(place) · \(d) from home"
                                }
                                return place
                            }
                            if !hideGps, let distKm = m.straightDistanceHomeKm {
                                let d = HouseUnits.formatDistanceKm(distKm, imperial: app.unitPrefs.isImperialDistance, decimals: 1)
                                return "\(d) from home"
                            }
                            return m.inHomeZone ? "At home" : "Away"
                        }()

                        Text(placeDesc)
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }

                    Spacer()

                    if let batt = m.batteryPct {
                        HStack(spacing: 4) {
                            Image(systemName: batt <= 15 ? "battery.25" : "battery.75")
                                .font(.system(size: 13))
                                .foregroundStyle(batt <= 15 ? t.alert : t.inkMuted)
                            Text("\(batt)%")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(batt <= 15 ? t.alert : t.ink)
                        }
                    }
                }

                if let issue = m.healthIssue {
                    Text(issue)
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.alert)
                }

                HStack {
                    if m.lastUpdatedSec > 0 {
                        Text("Updated \(Self.formatRelativeSince(m.lastUpdatedSec))")
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkDim)
                    }
                    Spacer()
                    WcFlowLayout(spacing: 6, lineSpacing: 6) {
                        WcChip("Message", symbol: "message.fill") {
                            app.openFamilyChat(peerId: m.personId)
                        }
                        if let notifySvc = HouseholdDFeatures.findNotifyServiceForPerson(
                            personId: m.personId,
                            personName: m.name,
                            notifyServices: Array(app.haState.notifyServices),
                            entities: app.haState.entities
                        ) {
                            WcChip("Ring", symbol: "bell.and.waves.left.and.right.fill") {
                                Task { await app.ringLostPhone(personName: m.name, notifyService: notifySvc) }
                            }
                        }
                        WcChip("Find Nearby", symbol: "dot.radiowaves.left.and.right") {
                            bleRadarTargetName = m.name
                        }
                        if !hideGps, let lat = m.lat, let lon = m.lon,
                           let url = URL(string: "https://maps.apple.com/?ll=\(lat),\(lon)&q=\(m.name.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "Member")") {
                            WcChip("Maps", symbol: "map.fill") {
                                openURL(url)
                            }
                        }
                        if canControlPause {
                            Menu {
                                if m.isPaused {
                                    Button("Resume Location Sharing") {
                                        app.setFamilyMemberPause(personId: m.personId, durationMinutes: 0)
                                    }
                                } else {
                                    Button("Pause 30 minutes") {
                                        app.setFamilyMemberPause(personId: m.personId, durationMinutes: 30)
                                    }
                                    Button("Pause 2 hours") {
                                        app.setFamilyMemberPause(personId: m.personId, durationMinutes: 120)
                                    }
                                    Button("Pause 12 hours") {
                                        app.setFamilyMemberPause(personId: m.personId, durationMinutes: 720)
                                    }
                                }
                            } label: {
                                HStack(spacing: 5) {
                                    Image(systemName: m.isPaused ? "play.circle.fill" : "pause.circle.fill")
                                        .font(.system(size: 12, weight: .semibold))
                                    Text(m.isPaused ? "Resume" : "Pause")
                                        .font(WcFont.bodySmSemi)
                                }
                                .foregroundStyle(m.isPaused ? t.accent2 : t.ink)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(Capsule().fill(t.sunken))
                                .overlay(Capsule().strokeBorder(t.border, lineWidth: 1))
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Places & Tracked Tags

    @ViewBuilder
    private func placesCard(_ places: [ResolvedPlace]) -> some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Saved Places", subtitle: "\(places.count) geofences")
                ForEach(places) { p in
                    HStack {
                        Image(systemName: p.id == "zone.home" ? "house.fill" : "mappin.circle.fill")
                            .foregroundStyle(p.id == "zone.home" ? t.accent2 : t.accent)
                        Text(p.name)
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                        Spacer()
                        let radiusTxt: String = app.unitPrefs.isImperialDistance
                            ? "\(Int((p.radiusMeters * 3.28084).rounded())) ft"
                            : "\(Int(p.radiusMeters.rounded())) m"
                        Text("\(p.isHaZone ? "HA Zone" : "Custom") · \(radiusTxt)")
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkMuted)
                    }
                    .padding(.vertical, 4)
                }
            }
        }
    }

    @ViewBuilder
    private func tagsCard(_ tags: [TrackedTagStatus], hideGps: Bool) -> some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Tracked Items")
                ForEach(tags) { tag in
                    HStack {
                        Image(systemName: "tag.fill")
                            .foregroundStyle(t.amber)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(tag.name)
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            Text(tag.stateLabel)
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                        if let batt = tag.batteryPct {
                            Text("\(batt)%")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(batt <= 15 ? t.alert : t.inkMuted)
                        }
                        Button {
                            bleRadarTargetName = tag.name
                        } label: {
                            Image(systemName: "dot.radiowaves.left.and.right")
                                .foregroundStyle(t.accent2)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Find \(tag.name) nearby with Bluetooth")
                        if !hideGps, let lat = tag.lat, let lon = tag.lon,
                           let url = URL(string: "https://maps.apple.com/?ll=\(lat),\(lon)") {
                            Button { openURL(url) } label: {
                                Image(systemName: "map.fill")
                                    .foregroundStyle(t.accent)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, 4)
                }
            }
        }
    }

    private func colorFromHex(_ hex: String) -> Color {
        let clean = hex.trimmingCharacters(in: CharacterSet(charactersIn: "#"))
        guard let val = UInt32(clean, radix: 16) else { return t.accent }
        return Color(hex: val)
    }

    private static func formatRelativeSince(_ epochSec: Double) -> String {
        let diff = max(0, Date().timeIntervalSince1970 - epochSec)
        if diff < 60 { return "just now" }
        let mins = Int(diff / 60)
        if mins < 60 { return "\(mins)m ago" }
        let hours = mins / 60
        if hours < 24 { return "\(hours)h ago" }
        return "\(hours / 24)d ago"
    }
}

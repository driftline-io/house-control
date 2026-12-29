import SwiftUI
import AVKit
import AudioToolbox
import HouseCore

/// Security & Multi-Camera Wall tab matching Android `SecurityAndHealthUi.kt`:
/// Alarm Control Panel, Live WebRTC/HLS Camera Wall + Fullscreen Sheet with Doorbell Replies,
/// Locks & Label-Aware Perimeter Sensors, Security Timeline, and Persistent Notifications.
struct SecurityTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    @State private var alarmCode = ""
    @State private var streamAllLive = false
    @State private var expandedCamera: Entity?
    @State private var notifications: [HaNotification] = []
    @State private var securityEvents: [(entry: LogbookEntry, tag: String)] = []
    @State private var eventFilter: String = "All"
    @State private var loadingEvents = false
    @State private var pendingDoctorPatch: EntityDoctorPatch? = nil

    private var alarm: Entity? {
        EntityResolver.primaryAlarm(entities: app.visibleEntities)
    }

    private var cameras: [Entity] {
        EntityResolver.cameras(entities: app.visibleEntities)
    }

    private var locks: [Entity] {
        app.visibleEntities.values
            .filter { $0.domain == "lock" && !EntityResolver.isEvEntity(config: app.config, entityId: $0.id) }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    private var perimeter: (sensors: [Entity], usingExplicitLabel: Bool) {
        SecurityClassifier.selectPerimeterSensors(
            entities: app.visibleEntities,
            labelsOf: app.haState.labelsOf,
            config: app.config
        )
    }

    private var openPerimeterCount: Int {
        perimeter.sensors.filter { $0.isOn || $0.state == "open" || $0.state == "opening" }.count
    }

    private var unlockedLocksCount: Int {
        locks.filter { $0.state != "locked" }.count
    }

    private var hasAnySecurityEntities: Bool {
        alarm != nil || !cameras.isEmpty || !locks.isEmpty || !perimeter.sensors.isEmpty || !notifications.isEmpty
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if !hasAnySecurityEntities {
                    EmptyStateCard(
                        symbol: "shield.slash",
                        title: "No Security Devices Found",
                        message: "Alarms, smart locks, cameras, and door or window sensors from Home Assistant will appear here."
                    )
                } else {
                    summaryStatusBanner
                    if let alarm {
                        alarmPanelCard(alarm)
                    }
                    if !cameras.isEmpty {
                        camerasSection
                    }
                    if !locks.isEmpty || !perimeter.sensors.isEmpty {
                        locksAndPerimeterSection
                    }
                    if !notifications.isEmpty {
                        notificationsCard
                    }
                    securityTimelineCard
                    if app.haState.isAdmin && !app.isRestrictedSession && !app.forcedKidMode {
                        let doctorReport = EntityDoctorAdapter.scan(config: app.config.entities, entities: app.haState.entities, areaOf: app.haState.areaOf)
                        if doctorReport.totalIssues > 0 {
                            WcCard(padding: 16) {
                                VStack(alignment: .leading, spacing: 10) {
                                    WcSectionHeader("Setup Doctor", subtitle: "\(doctorReport.scannedRefs) entities checked")
                                    ForEach(Array((doctorReport.missingIssues + doctorReport.unavailableIssues + doctorReport.unassignedAreaIssues).prefix(6))) { issue in
                                        HStack(alignment: .top, spacing: 10) {
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text("\(issue.friendlyName) · \(issue.category)").font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                                Text(issue.detail).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                            }
                                            Spacer(minLength: 6)
                                            if let patch = issue.patch {
                                                Button("Review Fix") {
                                                    pendingDoctorPatch = patch
                                                }
                                                .font(WcFont.micro)
                                                .foregroundStyle(t.accent)
                                            }
                                        }
                                    }
                                    Text("Open Settings -> Configure Entities -> Check Setup for the full scan.")
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.inkDim)
                                }
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 90)
        }
        .task(id: app.haState.link) {
            if app.haState.link == .online {
                await refreshSecurityFeeds()
            }
        }
        .sheet(item: $expandedCamera) { cam in
            FullscreenCameraSheet(camera: cam)
                .environment(app)
                .environment(\.wcTokens, t)
        }
        .sheet(isPresented: Binding(get: { app.showBedtimeQuietSheet }, set: { app.showBedtimeQuietSheet = $0 })) {
            BedtimeQuietCheckSheet()
                .environment(app)
                .environment(\.wcTokens, t)
        }
        .confirmationDialog(
            "Apply Entity Replacement?",
            isPresented: Binding(get: { pendingDoctorPatch != nil }, set: { if !$0 { pendingDoctorPatch = nil } }),
            titleVisibility: .visible
        ) {
            if let patch = pendingDoctorPatch {
                Button("Apply Fix") {
                    let fixed = EntityDoctorAdapter.applyPatch(config: app.config.entities, patch: patch)
                    app.saveEntityConfig(fixed)
                    app.showToast("Updated \(patch.slotLabel) to \(patch.toEntityId)")
                    pendingDoctorPatch = nil
                }
            }
            Button("Cancel", role: .cancel) { pendingDoctorPatch = nil }
        } message: {
            if let patch = pendingDoctorPatch {
                Text("Replace missing \(patch.fromEntityId) in \(patch.slotLabel) with \(patch.toEntityId)?")
            }
        }
    }

    // MARK: - Top Security Health Summary

    private var summaryStatusBanner: some View {
        let issues = unlockedLocksCount + openPerimeterCount
        let allSecure = issues == 0
        let tint = allSecure ? t.accent2 : t.amber

        return WcCard(padding: 16, activeTint: tint) {
            HStack(spacing: 12) {
                ZStack {
                    Circle()
                        .fill(tint.opacity(0.18))
                        .frame(width: 44, height: 44)
                    Image(systemName: allSecure ? "checkmark.shield.fill" : "exclamationmark.shield.fill")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(tint)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(allSecure ? "Perimeter Secure" : "\(issues) Security Attention Item\(issues == 1 ? "" : "s")")
                        .font(WcFont.title)
                        .foregroundStyle(t.ink)
                    Text("\(locks.count - unlockedLocksCount)/\(locks.count) locked · \(openPerimeterCount) door/window open · \(cameras.count) cameras")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkMuted)
                }
                Spacer()
                if unlockedLocksCount > 0 {
                    WcChip("Lock All", symbol: "lock.fill", active: true, activeColor: t.accent2) {
                        let calls = locks.filter { $0.state != "locked" }.map {
                            ServiceCallSpec(domain: "lock", service: "lock", entityId: $0.id)
                        }
                        app.executeServiceCalls(calls)
                        app.showToast("Locking \(calls.count) door(s)")
                    }
                }
                WcChip("Bedtime", symbol: "moon.zzz.fill") {
                    app.showBedtimeQuietSheet = true
                }
            }
        }
    }

    // MARK: - Alarm Control Panel

    private func alarmPanelCard(_ alarm: Entity) -> some View {
        let armed = alarm.state.hasPrefix("armed")
        let triggered = alarm.state == "triggered" || alarm.state == "pending"
        let tint = triggered ? t.alert : (armed ? t.accent : t.accent2)
        let needsCode = alarm.str("code_format") != nil

        return WcCard(padding: 18, activeTint: triggered ? t.alert : (armed ? t.accent : nil)) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader(alarm.name) {
                    StatusBadge(text: alarm.state.replacingOccurrences(of: "_", with: " ").uppercased(), color: tint)
                }

                if needsCode {
                    SecureField("Alarm PIN code", text: $alarmCode)
                        .keyboardType(.numberPad)
                        .font(WcFont.body)
                        .foregroundStyle(t.ink)
                        .padding(11)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    alarmActionChip(alarm, label: "Disarm", service: "alarm_disarm", symbol: "shield.slash", active: alarm.state == "disarmed", color: t.accent2)
                    alarmActionChip(alarm, label: "Arm Home", service: "alarm_arm_home", symbol: "house.fill", active: alarm.state == "armed_home", color: t.accent)
                    alarmActionChip(alarm, label: "Arm Away", service: "alarm_arm_away", symbol: "figure.walk", active: alarm.state == "armed_away", color: t.amber)
                    alarmActionChip(alarm, label: "Arm Night", service: "alarm_arm_night", symbol: "moon.fill", active: alarm.state == "armed_night", color: Color(hex: 0x6366F1))
                }
            }
        }
    }

    private func alarmActionChip(_ alarm: Entity, label: String, service: String, symbol: String, active: Bool, color: Color) -> some View {
        WcChip(label, symbol: symbol, active: active, activeColor: color) {
            var data: JSONObject = [:]
            if !alarmCode.isEmpty { data["code"] = .string(alarmCode) }
            Haptics.medium()
            Task {
                try? await app.ha.callService(domain: "alarm_control_panel", service: service, entityId: alarm.id, data: data)
            }
            alarmCode = ""
        }
    }

    // MARK: - Live Multi-Camera Wall

    private var camerasSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            WcSectionHeader("Cameras", subtitle: "\(cameras.count) feeds · 90s warm WebRTC pool") {
                WcChip(
                    streamAllLive ? "Stop Wall" : "Stream All Live",
                    symbol: streamAllLive ? "stop.fill" : "play.fill",
                    active: streamAllLive,
                    activeColor: t.alert
                ) {
                    streamAllLive.toggle()
                }
            }

            LazyVGrid(columns: [GridItem(.adaptive(minimum: 280, maximum: 520), spacing: 12)], spacing: 12) {
                ForEach(Array(cameras.enumerated()), id: \.element.id) { idx, cam in
                    Button {
                        Haptics.light()
                        expandedCamera = cam
                    } label: {
                        WcCard(padding: 0, cornerRadius: 22) {
                            VStack(alignment: .leading, spacing: 0) {
                                CameraSurfaceView(
                                    entityId: cam.id,
                                    liveRequested: streamAllLive,
                                    muted: true,
                                    startDelayMs: UInt64(idx) * 350
                                )
                                .aspectRatio(16.0 / 9.0, contentMode: .fit)

                                HStack(spacing: 10) {
                                    Image(systemName: "video.fill")
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundStyle(t.accent)
                                    Text(cam.name)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                        .lineLimit(1)
                                    Spacer()
                                    Text("Tap to expand")
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.inkDim)
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 11)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    // MARK: - Locks & Perimeter Sensors

    private var locksAndPerimeterSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            if !locks.isEmpty {
                WcSectionHeader("Locks")
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 240, maximum: 440), spacing: 10)], spacing: 10) {
                    ForEach(locks) { lock in
                        DeviceEntityRowCard(entity: lock)
                    }
                }
            }

            if !perimeter.sensors.isEmpty {
                WcSectionHeader(
                    "Doors & Windows",
                    subtitle: perimeter.usingExplicitLabel ? "Filtered by HA \"security\" label" : "\(perimeter.sensors.count) perimeter sensors"
                )
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 165, maximum: 260), spacing: 10)], spacing: 10) {
                    ForEach(perimeter.sensors) { sensor in
                        let isOpen = sensor.isOn || sensor.state == "open" || sensor.state == "opening"
                        WcCard(padding: 13, cornerRadius: 18, activeTint: isOpen ? t.alert : nil) {
                            HStack(spacing: 10) {
                                Image(systemName: isOpen ? "door.left.hand.open" : "door.left.hand.closed")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundStyle(isOpen ? t.alert : t.accent2)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(sensor.name)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                        .lineLimit(1)
                                    Text(isOpen ? "Open" : "Closed")
                                        .font(WcFont.micro)
                                        .foregroundStyle(isOpen ? t.alert : t.inkMuted)
                                }
                                Spacer()
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Persistent Notifications

    private var notificationsCard: some View {
        WcCard(padding: 18, activeTint: t.amber) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Home Assistant Alerts", subtitle: "\(notifications.count) active")
                ForEach(notifications) { note in
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: "bell.badge.fill")
                            .foregroundStyle(t.amber)
                            .padding(.top, 2)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(note.title)
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.ink)
                            Text(note.message)
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                        Button {
                            Task {
                                try? await app.ha.dismissNotification(note.id)
                                notifications.removeAll { $0.id == note.id }
                            }
                        } label: {
                            Image(systemName: "xmark")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundStyle(t.inkDim)
                                .padding(6)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    // MARK: - Security Event Timeline

    private var securityTimelineCard: some View {
        let tags = ["All", "Person", "Vehicle", "Doorbell", "Package", "Locks", "Doors", "Motion"]
        let filtered = securityEvents.filter { eventFilter == "All" || $0.tag == eventFilter }

        return WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Security Activity", subtitle: "Last 24 hours") {
                    Button {
                        Task { await refreshSecurityFeeds() }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(t.inkMuted)
                    }
                    .buttonStyle(.plain)
                }

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(tags, id: \.self) { tag in
                            WcChip(tag, active: eventFilter == tag) {
                                eventFilter = tag
                            }
                        }
                    }
                }

                if loadingEvents && securityEvents.isEmpty {
                    ProgressView().frame(maxWidth: .infinity).padding(.vertical, 12)
                } else if filtered.isEmpty {
                    Text("No matching security events recorded in the last 24 hours.")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkDim)
                        .padding(.vertical, 6)
                } else {
                    ForEach(Array(filtered.prefix(25).enumerated()), id: \.offset) { idx, item in
                        let dt = Date(timeIntervalSince1970: Double(item.entry.whenMs) / 1000.0)
                        HStack(spacing: 10) {
                            StatusBadge(text: item.tag.uppercased(), color: tagColor(item.tag))
                            VStack(alignment: .leading, spacing: 1) {
                                Text(item.entry.name)
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(t.ink)
                                    .lineLimit(1)
                                Text(item.entry.message)
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkMuted)
                                    .lineLimit(1)
                            }
                            Spacer()
                            Text(dt, format: .dateTime.hour().minute())
                                .font(WcFont.micro)
                                .monospacedDigit()
                                .foregroundStyle(t.inkDim)
                        }
                        if idx < min(filtered.count, 25) - 1 {
                            Divider().overlay(t.border)
                        }
                    }
                }
            }
        }
    }

    private func tagColor(_ tag: String) -> Color {
        switch tag {
        case "Person", "Doorbell": return t.amber
        case "Locks": return t.accent2
        case "Vehicle", "Package": return t.accent
        case "Doors": return t.alert
        default: return Color(hex: 0x6366F1)
        }
    }

    private func refreshSecurityFeeds() async {
        loadingEvents = true
        defer { loadingEvents = false }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let startMs = nowMs - 24 * 3_600_000
        async let notesTask = try? app.ha.persistentNotifications()
        async let logTask = try? app.ha.logbookEvents(startMs: startMs, endMs: nowMs)
        let (notes, entries) = await (notesTask, logTask)
        if let notes { notifications = notes }
        if let entries {
            securityEvents = entries.reversed().compactMap { entry in
                guard let eid = entry.entityId, let entity = app.haState.entities[eid] else { return nil }
                let explicit = SecurityClassifier.hasSecurityLabel(entityId: eid, labelsOf: app.haState.labelsOf)
                guard let tag = SecurityClassifier.classifyEventTag(entity: entity, config: app.config, explicitlyLabeled: explicit) else {
                    return nil
                }
                return (entry, tag)
            }
        }
    }
}

// MARK: - Fullscreen Camera & Doorbell Live Call Sheet

struct FullscreenCameraSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    let camera: Entity
    var isRinging: Bool = false
    var onHangUp: (() -> Void)? = nil

    @State private var muted = true
    @State private var callAnswered = false
    @State private var callElapsedSec = 0
    @State private var interacted = false
    @State private var wantTwoWay = false
    @State private var twoWaySupported: Bool? = nil
    @State private var liveMicActive = false
    @State private var showRepliesPanel = true
    @State private var customReply = ""
    @State private var statusBanner: String? = nil
    @State private var clipMode = false
    @State private var nvrClips: [NvrEventClip] = []
    @State private var clipsLoading = false
    @State private var clipFilter: NvrEventKind = .all
    @State private var selectedClip: NvrEventClip? = nil
    @State private var clipPlayer: AVPlayer? = nil
    @State private var clipFallbackImage: Data? = nil
    @State private var clipsError: String? = nil
    @State private var clipPlaybackError: String? = nil
    @State private var clipsReloadNonce: Int = 0
    @State private var selectedHourBucket: Int? = nil
    @State private var clipThumbnails: [String: Data] = [:]
    @State private var confirmDoorUnlock = false

    private var isDoorbell: Bool {
        EntityResolver.doorbellCamera(config: app.config, entities: app.haState.entities)?.id == camera.id
    }

    private var allowDoorbellControls: Bool {
        !app.isRestrictedSession
    }

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        if isDoorbell && (isRinging || callAnswered) {
                            callStatusBanner
                        }

                        if clipMode {
                            Group {
                                if let player = clipPlayer, clipPlaybackError == nil {
                                    VideoPlayer(player: player)
                                } else {
                                    ZStack {
                                        Color(hex: 0x0B0F17)
                                        if let imgData = clipFallbackImage, let uiImg = UIImage(data: imgData) {
                                            Image(uiImage: uiImg).resizable().scaledToFill()
                                        }
                                        VStack(spacing: 8) {
                                            Text(
                                                clipPlaybackError
                                                    ?? (selectedClip == nil ? (clipsError ?? "No recorded clips in last 24h") : "Loading recorded clip…")
                                            )
                                            .font(WcFont.bodySm)
                                            .multilineTextAlignment(.center)
                                            .foregroundStyle(.white.opacity(0.9))
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 8)
                                            .background(Color.black.opacity(0.72), in: Capsule())
                                            if clipPlaybackError != nil || clipsError != nil {
                                                WcChip("Retry", symbol: "arrow.clockwise", active: true) {
                                                    clipPlaybackError = nil
                                                    clipsReloadNonce += 1
                                                }
                                            }
                                        }
                                        .padding(12)
                                    }
                                }
                            }
                            .aspectRatio(16.0 / 9.0, contentMode: .fit)
                            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                        } else {
                            CameraSurfaceView(
                                entityId: camera.id,
                                liveRequested: true,
                                muted: muted,
                                twoWayAudio: wantTwoWay,
                                micMuted: !liveMicActive,
                                onTwoWayStatus: { supported in
                                    twoWaySupported = supported
                                    if supported {
                                        statusBanner = "Live two-way talk connected"
                                    } else if wantTwoWay {
                                        wantTwoWay = false
                                        liveMicActive = false
                                        statusBanner = "Camera is listen-only — tap Talk to send a speaker voice reply"
                                    }
                                }
                            )
                            .aspectRatio(16.0 / 9.0, contentMode: .fit)
                            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                        }

                        HStack(spacing: 8) {
                            WcChip("Live Stream", symbol: "dot.radiowaves.left.and.right", active: !clipMode, activeColor: t.accent2) {
                                clipMode = false
                                clipPlayer?.pause()
                            }
                            WcChip(clipsLoading ? "Loading Clips…" : "Recorded Clips (\(nvrClips.count))", symbol: "film.stack", active: clipMode, activeColor: t.accent) {
                                clipMode = true
                                if selectedClip == nil { selectedClip = nvrClips.first }
                            }
                        }

                        if clipMode {
                            VStack(alignment: .leading, spacing: 8) {
                                HStack {
                                    Text("24H RECORDED CLIPS · MUTED BY DEFAULT")
                                        .font(WcFont.label)
                                        .foregroundStyle(t.accent)
                                    Spacer()
                                    WcChip("Jump to Live", active: false) {
                                        clipMode = false
                                        clipPlayer?.pause()
                                    }
                                }
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 6) {
                                        ForEach([NvrEventKind.all, .person, .vehicle, .parcel, .pet], id: \.rawValue) { kind in
                                            WcChip(kind.label, active: clipFilter == kind) {
                                                clipFilter = kind
                                                selectedHourBucket = nil
                                                let pool = kind == .all ? nvrClips : nvrClips.filter { $0.kind == kind }
                                                if let sel = selectedClip, !pool.contains(sel) { selectedClip = pool.first }
                                            }
                                        }
                                    }
                                }
                                let kindPool = clipFilter == .all ? nvrClips : nvrClips.filter { $0.kind == clipFilter }
                                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                                let buckets = NvrTimelineMath.bucketDensity(clips: kindPool, nowMs: nowMs, buckets: 24)
                                let maxBucketCount = max(1, buckets.map(\.count).max() ?? 1)
                                VStack(alignment: .leading, spacing: 4) {
                                    HStack(alignment: .bottom, spacing: 3) {
                                        ForEach(0..<buckets.count, id: \.self) { idx in
                                            let b = buckets[idx]
                                            let active = selectedHourBucket == idx
                                            let hFrac = b.count > 0 ? max(0.22, Double(b.count) / Double(maxBucketCount)) : 0.10
                                            let barColor: Color = {
                                                guard b.count > 0 else { return t.border.opacity(0.6) }
                                                switch b.dominantKind {
                                                case .person: return t.amber
                                                case .vehicle: return t.accent
                                                case .parcel: return Color(hex: 0x8B5CF6)
                                                default: return t.accent2
                                                }
                                            }()
                                            Button {
                                                if selectedHourBucket == idx {
                                                    selectedHourBucket = nil
                                                } else {
                                                    selectedHourBucket = idx
                                                    let centerFrac = (b.startFrac + b.endFrac) * 0.5
                                                    let targetMs = NvrTimelineMath.fractionToEpochMs(centerFrac, nowMs: nowMs)
                                                    if let near = NvrTimelineMath.clipNearEpoch(clips: kindPool, targetMs: targetMs, toleranceMs: 90 * 60_000) {
                                                        selectedClip = near
                                                    }
                                                }
                                            } label: {
                                                VStack {
                                                    Spacer(minLength: 0)
                                                    RoundedRectangle(cornerRadius: 2, style: .continuous)
                                                        .fill(active ? t.ink : barColor)
                                                        .frame(height: CGFloat(hFrac) * 30.0)
                                                }
                                                .frame(maxWidth: .infinity, minHeight: 34, maxHeight: 34)
                                            }
                                            .buttonStyle(.plain)
                                            .accessibilityLabel("\(24 - idx) hours ago: \(b.count) events")
                                        }
                                    }
                                    HStack {
                                        Text("-24h").font(WcFont.micro).foregroundStyle(t.inkDim)
                                        Spacer()
                                        Text("-12h").font(WcFont.micro).foregroundStyle(t.inkDim)
                                        Spacer()
                                        Text(selectedHourBucket == nil ? "Now" : "Filtered")
                                            .font(WcFont.micro)
                                            .foregroundStyle(selectedHourBucket == nil ? t.inkDim : t.accent)
                                    }
                                }
                                .padding(8)
                                .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(t.sunken))

                                if let clipsError {
                                    HStack {
                                        Text(clipsError)
                                            .font(WcFont.bodySm)
                                            .foregroundStyle(t.alert)
                                        Spacer()
                                        WcChip("Retry", symbol: "arrow.clockwise") {
                                            clipsReloadNonce += 1
                                        }
                                    }
                                }
                                let shown: [NvrEventClip] = {
                                    guard let bucketIdx = selectedHourBucket, bucketIdx < buckets.count else { return kindPool }
                                    let b = buckets[bucketIdx]
                                    let winStart = NvrTimelineMath.fractionToEpochMs(b.startFrac, nowMs: nowMs)
                                    let winEnd = NvrTimelineMath.fractionToEpochMs(b.endFrac, nowMs: nowMs)
                                    let sub = kindPool.filter { $0.startMs >= winStart - 30 * 60_000 && $0.startMs <= winEnd + 30 * 60_000 }
                                    return sub.isEmpty ? kindPool : sub
                                }()
                                if shown.isEmpty {
                                    HStack {
                                        Text("No matching clips recorded in the last 24 hours.")
                                            .font(WcFont.bodySm)
                                            .foregroundStyle(t.inkMuted)
                                        Spacer()
                                        WcChip("Refresh", symbol: "arrow.clockwise") {
                                            clipsReloadNonce += 1
                                        }
                                    }
                                } else {
                                    ScrollView(.horizontal, showsIndicators: false) {
                                        HStack(spacing: 8) {
                                            ForEach(shown) { clip in
                                                let active = selectedClip?.id == clip.id
                                                Button {
                                                    selectedClip = clip
                                                } label: {
                                                    VStack(alignment: .leading, spacing: 5) {
                                                        ZStack {
                                                            Color(hex: 0x0B0F17)
                                                            if let data = clipThumbnails[clip.id], let img = UIImage(data: data) {
                                                                Image(uiImage: img)
                                                                    .resizable()
                                                                    .scaledToFill()
                                                            } else {
                                                                Image(systemName: "film")
                                                                    .font(.system(size: 15, weight: .medium))
                                                                    .foregroundStyle(.white.opacity(0.45))
                                                            }
                                                        }
                                                        .frame(width: 112, height: 64)
                                                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

                                                        Text(clip.label)
                                                            .font(WcFont.bodySmSemi)
                                                            .foregroundStyle(active ? t.accent : t.ink)
                                                            .lineLimit(1)
                                                        Text(NvrTimelineMath.formatClipTime(clip.startMs))
                                                            .font(WcFont.micro)
                                                            .foregroundStyle(t.inkMuted)
                                                            .lineLimit(1)
                                                    }
                                                    .frame(width: 112)
                                                    .padding(6)
                                                    .background(RoundedRectangle(cornerRadius: 11, style: .continuous).fill(active ? t.accent.opacity(0.14) : t.sunken))
                                                    .overlay(RoundedRectangle(cornerRadius: 11, style: .continuous).strokeBorder(active ? t.accent : t.border, lineWidth: 1))
                                                }
                                                .buttonStyle(.plain)
                                                .task(id: clip.id) {
                                                    guard clipThumbnails[clip.id] == nil, !clip.snapshotUrl.isEmpty else { return }
                                                    if let data = try? await app.ha.proxyImage(path: clip.snapshotUrl) {
                                                        if clipThumbnails.count > 24, let drop = clipThumbnails.keys.first {
                                                            clipThumbnails.removeValue(forKey: drop)
                                                        }
                                                        clipThumbnails[clip.id] = data
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            .padding(12)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.surface))
                        }

                        if isDoorbell && allowDoorbellControls {
                            doorbellCallBar
                        }

                        if let statusBanner, !statusBanner.isEmpty {
                            Text(statusBanner)
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.accent)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }

                        // Quick Door, Porch Light & Audio Controls
                        WcFlowLayout(spacing: 8, lineSpacing: 8) {
                            if !isDoorbell {
                                WcChip(
                                    muted ? "Unmute Audio" : "Mute Audio",
                                    symbol: muted ? "speaker.slash.fill" : "speaker.wave.2.fill",
                                    active: !muted,
                                    activeColor: t.accent
                                ) {
                                    muted.toggle()
                                }
                            }

                            if allowDoorbellControls, let lock = EntityResolver.primaryLock(config: app.config, entities: app.haState.entities) {
                                let locked = lock.state == "locked"
                                WcChip(
                                    locked ? "Unlock \(lock.name)…" : "Lock \(lock.name)",
                                    symbol: locked ? "lock.fill" : "lock.open.fill",
                                    active: !locked,
                                    activeColor: t.alert
                                ) {
                                    interacted = true
                                    if locked {
                                        confirmDoorUnlock = true
                                    } else {
                                        app.toggleEntity(lock)
                                    }
                                }
                            }

                            if allowDoorbellControls, let light = EntityResolver.doorbellLight(config: app.config, entities: app.haState.entities) {
                                WcChip(
                                    light.name,
                                    symbol: light.isOn ? "lightbulb.fill" : "lightbulb",
                                    active: light.isOn,
                                    activeColor: t.amber
                                ) {
                                    interacted = true
                                    app.toggleEntity(light)
                                }
                            }

                            if isDoorbell && allowDoorbellControls {
                                WcChip("Doorbell Settings", symbol: "slider.horizontal.3") {
                                    interacted = true
                                    app.showDoorbellSettings = true
                                }
                            }
                        }

                        if isDoorbell && allowDoorbellControls && showRepliesPanel {
                            doorbellRepliesCard
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle(camera.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(isDoorbell && (isRinging || callAnswered) ? "Hang Up" : "Done") {
                        hangUpAndDismiss()
                    }
                    .font(WcFont.bodySmSemi)
                    .foregroundStyle(isDoorbell && (isRinging || callAnswered) ? t.alert : t.accent)
                }
            }
            .task(id: "\(camera.id)_\(isRinging)") {
                guard isRinging else { return }
                if app.shouldPlayDoorbellRingSound {
                    for idx in 0..<2 {
                        guard !Task.isCancelled, !callAnswered, !interacted else { break }
                        AudioServicesPlaySystemSound(1007)
                        if idx == 0 {
                            try? await Task.sleep(for: .milliseconds(1600))
                        }
                    }
                }
                let autoSec = app.config.entities.doorbellAutoDismissSec
                if autoSec > 0 {
                    try? await Task.sleep(for: .seconds(min(max(autoSec, 10), 600)))
                    if !Task.isCancelled && !callAnswered && !interacted {
                        hangUpAndDismiss()
                    }
                }
            }
            .task(id: callAnswered) {
                guard callAnswered else {
                    callElapsedSec = 0
                    return
                }
                while !Task.isCancelled && callAnswered {
                    try? await Task.sleep(for: .seconds(1))
                    if !Task.isCancelled && callAnswered {
                        callElapsedSec += 1
                    }
                }
            }
            .onDisappear {
                clipPlayer?.pause()
                clipPlayer = nil
                app.intercomAudio.cancelRecording()
                if wantTwoWay {
                    wantTwoWay = false
                    liveMicActive = false
                    CameraStreamPool.shared.invalidate(camera.id)
                }
            }
            .confirmationDialog(
                "Unlock Primary Door?",
                isPresented: $confirmDoorUnlock,
                titleVisibility: .visible
            ) {
                if let lock = EntityResolver.primaryLock(config: app.config, entities: app.haState.entities) {
                    Button("Unlock \(lock.name)", role: .destructive) {
                        interacted = true
                        app.toggleEntity(lock)
                    }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Confirm before unlocking the entry door.")
            }
            .task(id: "\(camera.id)_\(clipsReloadNonce)") {
                clipsLoading = true
                let res = await app.ha.loadNvrClipsResult(
                    cameraEntityId: camera.id,
                    cameraName: camera.name,
                    pinnedFrigateUrl: app.config.entities.frigateUrl,
                    forceRefresh: clipsReloadNonce > 0
                )
                nvrClips = res.clips
                clipsError = res.error
                if selectedClip == nil || !res.clips.contains(where: { $0.id == selectedClip?.id }) {
                    selectedClip = res.clips.first
                }
                clipsLoading = false
            }
            .task(id: "\(clipMode)_\(selectedClip?.id ?? "")_\(clipsReloadNonce)") {
                clipPlayer?.pause()
                clipPlayer = nil
                clipFallbackImage = nil
                clipPlaybackError = nil
                guard clipMode, let clip = selectedClip, let url = URL(string: clip.clipUrl) else { return }
                let headers = await app.ha.trustedMediaAuthHeaders(for: clip.clipUrl)
                let asset = headers.isEmpty
                    ? AVURLAsset(url: url)
                    : AVURLAsset(url: url, options: ["AVURLAssetHTTPHeaderFieldsKey": headers])
                let item = AVPlayerItem(asset: asset)
                let player = AVPlayer(playerItem: item)
                player.isMuted = muted
                player.play()
                clipPlayer = player
                if !clip.snapshotUrl.isEmpty, let snap = try? await app.ha.proxyImage(path: clip.snapshotUrl) {
                    clipFallbackImage = snap
                }
                while !Task.isCancelled && clipMode && selectedClip?.id == clip.id {
                    if item.status == .failed {
                        player.pause()
                        clipPlayer = nil
                        clipPlaybackError = item.error?.localizedDescription ?? "Clip playback unavailable — showing snapshot"
                        break
                    }
                    if item.status == .readyToPlay {
                        break
                    }
                    try? await Task.sleep(for: .milliseconds(150))
                }
            }
            .onChange(of: muted) { _, nextMuted in
                clipPlayer?.isMuted = nextMuted
            }
        }
    }

    private var callStatusBanner: some View {
        let recording = app.intercomAudio.isRecording
        let tint = callAnswered ? t.accent2 : t.amber
        let label: String = {
            if callAnswered {
                let mm = callElapsedSec / 60
                let ss = callElapsedSec % 60
                if wantTwoWay && liveMicActive { return String(format: "LIVE TALK · %d:%02d", mm, ss) }
                if recording { return String(format: "SPEAKING · 0:%02d", Int(app.intercomAudio.recordingSeconds)) }
                return String(format: "CONNECTED · %d:%02d", mm, ss)
            }
            return "DOORBELL RINGING"
        }()

        return HStack(spacing: 10) {
            Image(systemName: callAnswered ? "phone.connection.fill" : "bell.and.waves.left.and.right.fill")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(tint)
            Text(label)
                .font(WcFont.label)
                .tracking(1.1)
                .foregroundStyle(tint)
                .lineLimit(1)
            Spacer(minLength: 4)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(tint.opacity(0.14)))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(tint.opacity(0.35), lineWidth: 1))
    }

    private var doorbellCallBar: some View {
        let recording = app.intercomAudio.isRecording
        let talkTint: Color = {
            if recording { return t.alert }
            if wantTwoWay && liveMicActive { return t.accent2 }
            if isRinging && !callAnswered { return t.accent2 }
            return t.accent
        }()
        let talkLabel: String = {
            if recording { return "Send Voice" }
            if wantTwoWay && liveMicActive { return "Mute Mic" }
            if wantTwoWay && !liveMicActive { return "Unmute" }
            if isRinging && !callAnswered { return "Answer" }
            return "Talk"
        }()
        let talkSymbol: String = {
            if recording { return "paperplane.fill" }
            if wantTwoWay && !liveMicActive { return "mic.slash.fill" }
            if isRinging && !callAnswered { return "phone.fill" }
            return "mic.fill"
        }()

        return HStack(spacing: 8) {
            callActionButton(title: talkLabel, symbol: talkSymbol, bg: talkTint, fg: .white, labelColor: (recording || (wantTwoWay && liveMicActive)) ? talkTint : t.ink) {
                Task { await handleTalkTap() }
            }
            callActionButton(
                title: muted ? "Listen" : "Audio On",
                symbol: muted ? "speaker.slash.fill" : "speaker.wave.2.fill",
                bg: muted ? t.surface : t.accent.opacity(0.18),
                fg: muted ? t.ink : t.accent,
                labelColor: muted ? t.inkMuted : t.accent
            ) {
                interacted = true
                muted.toggle()
            }
            callActionButton(
                title: "Respond",
                symbol: "waveform.and.mic",
                bg: showRepliesPanel ? t.accent.opacity(0.18) : t.surface,
                fg: showRepliesPanel ? t.accent : t.ink,
                labelColor: showRepliesPanel ? t.accent : t.inkMuted
            ) {
                interacted = true
                showRepliesPanel.toggle()
            }
            callActionButton(
                title: (isRinging && !callAnswered) ? "Ignore" : "Hang Up",
                symbol: "phone.down.fill",
                bg: t.alert,
                fg: .white,
                labelColor: t.alert
            ) {
                hangUpAndDismiss()
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 12)
        .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.sunken))
        .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.border, lineWidth: 1))
    }

    private func callActionButton(
        title: String,
        symbol: String,
        bg: Color,
        fg: Color,
        labelColor: Color,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            Haptics.medium()
            action()
        } label: {
            VStack(spacing: 5) {
                ZStack {
                    Circle()
                        .fill(bg)
                        .frame(width: 44, height: 44)
                    Image(systemName: symbol)
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(fg)
                }
                Text(title)
                    .font(WcFont.micro)
                    .foregroundStyle(labelColor)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.plain)
    }

    private var doorbellRepliesCard: some View {
        let replies = EntityResolver.doorbellQuickReplies(config: app.config)
        return WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Quick Replies & Response")
                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    ForEach(replies, id: \.self) { reply in
                        WcChip(reply, symbol: "waveform") {
                            interacted = true
                            Task { await app.sendDoorbellTextReply(reply) }
                        }
                    }
                }
                HStack(spacing: 8) {
                    TextField("Custom spoken reply…", text: $customReply)
                        .font(WcFont.body)
                        .foregroundStyle(t.ink)
                        .padding(10)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                        .onSubmit { sendCustomReply() }

                    Button {
                        sendCustomReply()
                    } label: {
                        Image(systemName: "paperplane.fill")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 40, height: 40)
                            .background(Circle().fill(t.accent))
                    }
                    .buttonStyle(.plain)
                    .disabled(customReply.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }

    private func sendCustomReply() {
        let txt = customReply.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !txt.isEmpty else { return }
        interacted = true
        customReply = ""
        Task { await app.sendDoorbellTextReply(txt) }
    }

    private func handleTalkTap() async {
        interacted = true
        callAnswered = true
        if app.config.entities.doorbellAutoUnmuteOnAnswer {
            muted = false
        }
        if app.config.entities.doorbellTwoWayTalk && twoWaySupported != false {
            if !wantTwoWay {
                wantTwoWay = true
                liveMicActive = true
                statusBanner = "Connecting live two-way audio…"
            } else {
                liveMicActive.toggle()
                statusBanner = liveMicActive ? "Microphone live" : "Microphone muted"
            }
            return
        }
        if app.intercomAudio.isRecording {
            if let clip = app.intercomAudio.stopRecordingClip() {
                statusBanner = "Sending voice reply…"
                await app.sendDoorbellVoiceReply(clip: clip)
                statusBanner = "Voice reply sent"
            } else {
                statusBanner = "Speak a little longer to send"
            }
        } else {
            let started = await app.intercomAudio.startRecording { clip in
                Task { await app.sendDoorbellVoiceReply(clip: clip) }
            }
            statusBanner = started ? "Recording voice reply — tap Send Voice when done" : "Microphone permission needed"
        }
    }

    private func hangUpAndDismiss() {
        Haptics.light()
        let shouldInvalidate = isDoorbell && (isRinging || callAnswered || wantTwoWay)
        app.intercomAudio.cancelRecording()
        wantTwoWay = false
        liveMicActive = false
        muted = true
        callAnswered = false
        if shouldInvalidate {
            CameraStreamPool.shared.invalidate(camera.id)
        }
        if let onHangUp {
            onHangUp()
        } else {
            dismiss()
        }
    }
}

/// Home Today & Readiness sub-pane inside Security Space (parity with Android `HomeTodaySecuritySubPane`).
struct HomeTodaySecuritySubPane: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @State private var visitFilter: String = "all"
    @State private var visitCamera: Entity? = nil

    private var locks: [Entity] {
        app.visibleEntities.values
            .filter { $0.domain == "lock" && !EntityResolver.isEvEntity(config: app.config, entityId: $0.id) }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    private var openPerimeter: [Entity] {
        SecurityClassifier.selectPerimeterSensors(
            entities: app.visibleEntities,
            labelsOf: app.haState.labelsOf,
            config: app.config
        ).sensors.filter { $0.isOn || $0.state == "open" || $0.state == "opening" }
    }

    private var lowBatteries: [HouseholdDFeatures.DeviceBatteryWatch] {
        HouseholdDFeatures.scanLowBatteries(
            entities: app.visibleEntities,
            lowThreshold: app.config.entities.lowBatteryThresholdPct
        )
    }

    var body: some View {
        let ec = app.config.entities
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                WcCard(padding: 16) {
                    VStack(alignment: .leading, spacing: 8) {
                        WcSectionHeader("Home Today & Readiness", subtitle: "Perimeter, bins, batteries, upkeep & front-door visits") {
                            if !ec.batons.batons.isEmpty {
                                WcChip("Care Log", symbol: "list.bullet.clipboard") {
                                    app.showCareLogSheet = true
                                }
                            }
                        }
                        let unlocked = locks.filter { $0.state != "locked" }
                        HStack(spacing: 10) {
                            StatusBadge(
                                text: unlocked.isEmpty ? "All \(locks.count) Locks Secured" : "\(unlocked.count) Unlocked",
                                color: unlocked.isEmpty ? t.accent2 : t.amber
                            )
                            StatusBadge(
                                text: openPerimeter.isEmpty ? "Perimeter Closed" : "\(openPerimeter.count) Open",
                                color: openPerimeter.isEmpty ? t.accent2 : t.alert
                            )
                        }
                        ForEach(openPerimeter.prefix(5)) { sensor in
                            HStack {
                                Image(systemName: "door.left.hand.open").foregroundStyle(t.alert)
                                Text(sensor.name).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                Spacer()
                                Text("Open").font(WcFont.micro).foregroundStyle(t.alert)
                            }
                        }
                    }
                }

                if !ec.wasteBins.isEmpty {
                    WcCard(padding: 16) {
                        VStack(alignment: .leading, spacing: 8) {
                            WcSectionHeader("Waste & Bin Collection")
                            ForEach(ec.wasteBins) { bin in
                                HStack {
                                    Circle().fill(Color(hex: UInt32(bin.colorHex & 0x00FF_FFFF))).frame(width: 10, height: 10)
                                    Text(bin.label).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                    Spacer()
                                    let val = !bin.entityId.isEmpty ? (app.visibleEntities[bin.entityId]?.state ?? bin.nextDateIso) : bin.nextDateIso
                                    Text(val.isEmpty ? "Scheduled" : val).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                }
                            }
                        }
                    }
                }

                if !lowBatteries.isEmpty {
                    WcCard(padding: 16, activeTint: t.amber) {
                        VStack(alignment: .leading, spacing: 8) {
                            WcSectionHeader("Low-Battery Device Watch", subtitle: "\(lowBatteries.count) sensor\(lowBatteries.count == 1 ? "" : "s") <= \(ec.lowBatteryThresholdPct)%")
                            ForEach(lowBatteries) { item in
                                HStack {
                                    Image(systemName: item.isCritical ? "battery.0percent" : "battery.25percent")
                                        .foregroundStyle(item.isCritical ? t.alert : t.amber)
                                    Text(item.name).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                    Spacer()
                                    Text("\(item.percent)%")
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(item.isCritical ? t.alert : t.amber)
                                }
                            }
                        }
                    }
                }

                WcCard(padding: 16) {
                    VStack(alignment: .leading, spacing: 10) {
                        WcSectionHeader("Upkeep & Maintenance", subtitle: ec.upkeepTasks.isEmpty ? "No recurring tasks logged" : "\(ec.upkeepTasks.count) tasks")
                        if ec.upkeepTasks.isEmpty {
                            Text("Add filter changes, smoke tests, or seasonal checks in Android or Config Sync.")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        } else {
                            ForEach(ec.upkeepTasks) { task in
                                let ageDays = task.lastDoneMs > 0 ? Int((nowMs - task.lastDoneMs) / 86_400_000) : nil
                                let overdue = ageDays == nil || (ageDays ?? 0) >= max(task.intervalDays, 1)
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(task.title).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                        Text(ageDays.map { "\($0)d ago · every \(task.intervalDays)d" } ?? "Never logged · every \(task.intervalDays)d")
                                            .font(WcFont.micro)
                                            .foregroundStyle(overdue ? t.amber : t.inkMuted)
                                    }
                                    Spacer()
                                    WcChip("Done", symbol: "checkmark", active: !overdue, activeColor: t.accent2) {
                                        var copy = ec
                                        copy.upkeepTasks = ec.upkeepTasks.map { cur in
                                            guard cur.id == task.id else { return cur }
                                            var updated = cur
                                            updated.lastDoneMs = nowMs
                                            return updated
                                        }
                                        app.saveEntityConfig(copy)
                                    }
                                }
                            }
                        }
                    }
                }

                if !ec.frontDoorVisits.isEmpty {
                    let filtered = visitFilter == "all"
                        ? ec.frontDoorVisits
                        : ec.frontDoorVisits.filter { $0.classification.lowercased() == visitFilter }
                    WcCard(padding: 16) {
                        VStack(alignment: .leading, spacing: 10) {
                            WcSectionHeader("Front Door Visits", subtitle: "\(filtered.count) recorded")
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 6) {
                                    ForEach(["all", "visitor", "delivery", "person", "vehicle"], id: \.self) { k in
                                        WcChip(k.capitalized, active: visitFilter == k) { visitFilter = k }
                                    }
                                }
                            }
                            ForEach(Array(filtered.prefix(10))) { visit in
                                Button {
                                    if !visit.cameraEntity.isEmpty, let cam = app.visibleEntities[visit.cameraEntity] {
                                        visitCamera = cam
                                    }
                                } label: {
                                    HStack {
                                        Image(systemName: visit.classification == "delivery" ? "shippingbox.fill" : "figure.walk")
                                            .foregroundStyle(t.accent)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(visit.label).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                            Text(Date(timeIntervalSince1970: Double(visit.ts) / 1000.0).formatted(date: .abbreviated, time: .shortened))
                                                .font(WcFont.micro)
                                                .foregroundStyle(t.inkMuted)
                                        }
                                        Spacer()
                                        if !visit.cameraEntity.isEmpty, app.visibleEntities[visit.cameraEntity] != nil {
                                            Image(systemName: "play.circle.fill").foregroundStyle(t.accent)
                                        }
                                    }
                                    .padding(.vertical, 4)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 90)
        }
        .sheet(item: $visitCamera) { cam in
            FullscreenCameraSheet(camera: cam)
                .environment(app)
                .environment(\.wcTokens, t)
        }
    }
}

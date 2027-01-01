import SwiftUI
import HouseCore

/// Adaptive navigation shell matching Android `Shell.kt`:
/// - Wide (`width >= 840 && height >= 600`, iPad landscape & large iPad): flush 88pt obsidian left rail.
/// - Narrow (iPhone & portrait split): 44pt floating menu button + 264pt floating dark rounded drawer.
/// Includes Incoming Intercom Banner, Quick Assistant/Intercom/Timer/Ambient buttons, and 6-second Undo toast.
struct ConsoleShell<Content: View>: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.houseMotionLevel) private var motionLevel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let content: () -> Content

    @State private var moreSheetOpen = false
    @State private var oledShiftX: CGFloat = 0
    @State private var oledShiftY: CGFloat = 0

    init(@ViewBuilder content: @escaping () -> Content) {
        self.content = content
    }

    private var currentHousePulse: HousePulseState {
        let ents = app.visibleEntities.values
        let urgent = ents.contains { e in
            (e.domain == "alarm_control_panel" && e.state == "triggered") ||
                (e.domain == "binary_sensor" && ["smoke", "gas", "moisture"].contains(e.str("device_class") ?? "") && e.state == "on")
        }
        let openEntry = ents.contains { e in
            (e.domain == "cover" && e.str("device_class") == "garage" && e.state == "open") ||
                (e.domain == "binary_sensor" && ["door", "garage_door"].contains(e.str("device_class") ?? "") && e.state == "on")
        }
        let exportKw = ents.compactMap { e ->
            guard e.domain == "sensor", e.id.contains("export") else { return nil }
            guard let v = Double(e.state) else { return nil }
            let unit = (e.str("unit_of_measurement") ?? "").lowercased()
            return unit == "w" ? v / 1000.0 : v
        }.first ?? 0.0
        let solarKw = ents.compactMap { e ->
            guard e.domain == "sensor", e.id.contains("solar") || e.id.contains("pv_power") else { return nil }
            guard let v = Double(e.state) else { return nil }
            let unit = (e.str("unit_of_measurement") ?? "").lowercased()
            return unit == "w" ? v / 1000.0 : v
        }.first ?? 0.0
        let loadKw = ents.compactMap { e ->
            guard e.domain == "sensor", e.id.contains("load_power") || e.id.contains("house_power") else { return nil }
            guard let v = Double(e.state) else { return nil }
            let unit = (e.str("unit_of_measurement") ?? "").lowercased()
            return unit == "w" ? v / 1000.0 : v
        }.first ?? 0.0
        let surplus = exportKw > 0.5 || (solarKw > loadKw + 0.5)
        let arriving = ents.contains { e in
            (e.domain == "person" && e.state.lowercased() == "arriving") ||
                (e.domain == "sensor" && e.id.contains("eta") && (Double(e.state).map { $0 > 0 && $0 <= 10 } ?? false))
        }
        return HousePulseEngine.evaluate(
            hasUrgentAlert: urgent,
            hasOpenEntry: openEntry,
            isSomeoneArrivingSoon: arriving,
            hasFreeSolarSurplus: surplus
        )
    }

    var body: some View {
        GeometryReader { geo in
            let wide = geo.size.width >= 680 && geo.size.height >= 540
            let canShift = wide && app.keepScreenAwake && motionLevel != .still && !reduceMotion
            let shiftX: CGFloat = canShift ? oledShiftX : 0
            let shiftY: CGFloat = canShift ? oledShiftY : 0
            ZStack(alignment: .leading) {
                t.canvas.ignoresSafeArea()

                if wide {
                    HStack(spacing: 0) {
                        wideRail
                            .offset(x: shiftX * 0.5, y: shiftY)
                        mainColumn(wide: true)
                            .offset(x: shiftX, y: shiftY)
                    }
                } else {
                    ZStack(alignment: .bottom) {
                        mainColumn(wide: false)
                        phoneBottomDock
                            .padding(.horizontal, 14)
                            .padding(.bottom, 10)
                    }
                }

                // Incoming Intercom or Family Message Banner at top
                if let incoming = app.activeIncomingIntercom {
                    VStack {
                        incomingIntercomBanner(incoming)
                            .padding(.horizontal, 16)
                            .padding(.top, 12)
                            .transition(.move(edge: .top).combined(with: .opacity))
                        Spacer()
                    }
                    .frame(maxWidth: .infinity)
                } else if let incomingMsg = app.activeIncomingFamilyMessage {
                    VStack {
                        incomingFamilyMessageBanner(incomingMsg)
                            .padding(.horizontal, 16)
                            .padding(.top, 12)
                            .transition(.move(edge: .top).combined(with: .opacity))
                        Spacer()
                    }
                    .frame(maxWidth: .infinity)
                }

                // Bottom overlays: 5-action receipt tray + 6-second Undo bar or transient toast
                VStack(spacing: 8) {
                    Spacer()
                    CommandReceiptTrayView()
                    if let undo = app.undoAction {
                        UndoToastBar(
                            label: undo.label,
                            onUndo: { app.triggerUndo() },
                            onDismiss: { app.dismissUndo() }
                        )
                        .padding(.horizontal, 16)
                        .padding(.bottom, 16)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                    } else if let toast = app.toastMessage {
                        Text(toast)
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.dockInk)
                            .lineLimit(2)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 18)
                            .padding(.vertical, 11)
                            .background(Capsule().fill(t.dockBg))
                            .overlay(Capsule().strokeBorder(Color.white.opacity(0.14), lineWidth: 1))
                            .shadow(color: Color.black.opacity(0.24), radius: 10, x: 0, y: 4)
                            .padding(.horizontal, 16)
                            .padding(.bottom, 16)
                            .transition(.move(edge: .bottom).combined(with: .opacity))
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.bottom, wide ? 0 : 72)
                .animation(motionLevel == .still ? nil : HouseMotion.springFocus, value: app.undoAction?.id)
                .animation(motionLevel == .still ? nil : HouseMotion.springFocus, value: app.toastMessage)
                .animation(motionLevel == .still ? nil : HouseMotion.springFocus, value: app.activeIncomingIntercom?.id)
                .animation(motionLevel == .still ? nil : HouseMotion.springFocus, value: app.activeIncomingFamilyMessage?.id)

                // 6.2 House Pulse: calm 4pt top/bottom edge aura
                HousePulseEdgeAuraView(pulse: currentHousePulse)
                    .allowsHitTesting(false)
            }
            .simultaneousGesture(
                TapGesture().onEnded {
                    app.resetAmbientIdleTimer()
                }
            )
            .task(id: "\(app.keepScreenAwake)-\(motionLevel.rawValue)-\(reduceMotion)") {
                guard app.keepScreenAwake, motionLevel != .still, !reduceMotion else {
                    oledShiftX = 0
                    oledShiftY = 0
                    return
                }
                let offsets: [(CGFloat, CGFloat)] = [(0, 0), (2, 1), (3, -1), (1, 2), (-2, 1), (-3, -1), (-1, -2)]
                var idx = 0
                while !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: 180_000_000_000)
                    guard !Task.isCancelled else { break }
                    idx = (idx + 1) % offsets.count
                    withAnimation(.easeInOut(duration: 1.5)) {
                        oledShiftX = offsets[idx].0
                        oledShiftY = offsets[idx].1
                    }
                }
            }
            .sheet(isPresented: $moreSheetOpen) {
                phoneMoreSheet
                    .environment(app)
                    .environment(\.wcTokens, t)
            }
        }
    }

    // MARK: - Incoming Intercom Banner

    private func incomingIntercomBanner(_ ev: IntercomEvent) -> some View {
        HStack(spacing: 12) {
            ZStack {
                Circle()
                    .fill(t.accent.opacity(0.22))
                    .frame(width: 38, height: 38)
                Image(systemName: ev.mediaContentId != nil ? "waveform" : "megaphone.fill")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(t.accent)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text("Intercom · \(ev.sender)")
                    .font(WcFont.micro)
                    .foregroundStyle(t.dockInkMuted)
                    .lineLimit(1)
                Text(ev.message.isEmpty ? "Voice note" : ev.message)
                    .font(WcFont.bodySmSemi)
                    .foregroundStyle(t.dockInk)
                    .lineLimit(2)
            }
            Spacer(minLength: 4)
            Button {
                Haptics.light()
                app.dismissIncomingIntercom()
                app.showIntercom = true
            } label: {
                Text("Reply")
                    .font(WcFont.bodySmSemi)
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
                    .foregroundStyle(.white)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(Capsule().fill(t.accent))
            }
            .buttonStyle(.plain)

            Button {
                app.dismissIncomingIntercom()
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(t.dockInkMuted)
                    .padding(6)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(t.dockBg))
        .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(t.accent.opacity(0.45), lineWidth: 1))
        .shadow(color: Color.black.opacity(0.35), radius: 16, x: 0, y: 6)
        .frame(maxWidth: 520)
    }

    // MARK: - Incoming Family Message Banner

    private func incomingFamilyMessageBanner(_ msg: FamilyMessage) -> some View {
        let indigo = Color(hex: 0x6366F1)
        let peerId = FamilyMessaging.peerId(for: msg, selfId: app.familySenderId)
        let isGroup = msg.recipientPersonId == FamilyMessaging.familyGroupId
        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 12) {
                ZStack {
                    Circle()
                        .fill(indigo.opacity(0.22))
                        .frame(width: 38, height: 38)
                    Image(systemName: msg.isVoiceNote ? "waveform" : "bubble.left.and.bubble.right.fill")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(indigo)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(isGroup ? "\(msg.senderName) · Family" : msg.senderName)
                        .font(WcFont.micro)
                        .foregroundStyle(t.dockInkMuted)
                    Text(msg.isVoiceNote ? "🎤 \(msg.text)" : msg.text)
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.dockInk)
                        .lineLimit(2)
                }
                Spacer(minLength: 4)
                Button {
                    app.dismissIncomingFamilyMessage()
                } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(t.dockInkMuted)
                        .padding(6)
                }
                .buttonStyle(.plain)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    if msg.isVoiceNote {
                        let playing = app.intercomAudio.activePlaybackKey == msg.id
                        Button {
                            Haptics.light()
                            Task { await app.playFamilyVoiceNote(msg) }
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: playing ? "stop.fill" : "play.fill")
                                Text(playing ? "Stop" : "Play")
                            }
                            .font(WcFont.micro)
                            .foregroundStyle(.white)
                            .padding(.horizontal, 11)
                            .padding(.vertical, 6)
                            .background(Capsule().fill(t.accent))
                        }
                        .buttonStyle(.plain)
                    }
                    Button {
                        Haptics.light()
                        app.dismissIncomingFamilyMessage()
                        app.openFamilyChat(peerId: peerId)
                    } label: {
                        Text("Open chat")
                            .font(WcFont.micro)
                            .foregroundStyle(.white)
                            .padding(.horizontal, 11)
                            .padding(.vertical, 6)
                            .background(Capsule().fill(indigo))
                    }
                    .buttonStyle(.plain)

                    ForEach(FamilyMessaging.quickReplies, id: \.self) { reply in
                        Button {
                            Haptics.light()
                            app.dismissIncomingFamilyMessage()
                            app.markFamilyThreadRead(msg.threadKey, at: msg.ts)
                            let targetName = isGroup ? "Family Chat" : (app.haState.entities[peerId]?.name ?? msg.senderName)
                            Task {
                                _ = try? await app.sendFamilyMessage(to: peerId, recipientName: targetName, text: reply)
                            }
                        } label: {
                            Text(reply)
                                .font(WcFont.micro)
                                .foregroundStyle(t.dockInk)
                                .padding(.horizontal, 11)
                                .padding(.vertical, 6)
                                .background(Capsule().fill(Color.white.opacity(0.12)))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(t.dockBg))
        .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(indigo.opacity(0.5), lineWidth: 1))
        .shadow(color: Color.black.opacity(0.35), radius: 16, x: 0, y: 6)
        .frame(maxWidth: 520)
    }

    // MARK: - Main Content Column + Top Bar

    private func mainColumn(wide: Bool) -> some View {
        VStack(spacing: 0) {
            ConsoleTopBar(wide: wide)
            Rectangle()
                .fill(t.border)
                .frame(height: 1)

            if let reason = app.haState.protocolReadOnlyReason, !reason.isEmpty {
                ProtocolReadOnlyBannerView(reason: reason)
            }

            content()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    // MARK: - iPhone Floating Bottom Thumb Dock & More Sheet

    private var phoneBottomDock: some View {
        let allowed = app.allowedTabs
        let pinnedCount = allowed.count > 4 ? 4 : allowed.count
        let dockTabs = Array(allowed.prefix(pinnedCount))
        let overflowTabs = Array(allowed.dropFirst(pinnedCount))
        let badges = app.tabBadges
        let activeInOverflow = overflowTabs.contains(app.activeTab)

        return VStack(spacing: 0) {
            HStack(spacing: 4) {
                ForEach(dockTabs) { tab in
                    let active = app.activeTab == tab && app.focusedAreaId == nil
                    phoneDockButton(
                        symbol: tab.symbolName,
                        label: tab.shortLabel,
                        active: active,
                        badge: badges[tab] ?? 0,
                        critical: app.criticalTabs.contains(tab)
                    ) {
                        Haptics.selection()
                        app.focusedAreaId = nil
                        app.activeTab = tab
                    }
                }
                phoneDockButton(
                    symbol: "ellipsis",
                    label: "More",
                    active: activeInOverflow || moreSheetOpen,
                    badge: overflowTabs.reduce(0) { $0 + (badges[$1] ?? 0) },
                    critical: overflowTabs.contains { app.criticalTabs.contains($0) }
                ) {
                    Haptics.light()
                    moreSheetOpen = true
                }
            }
            .padding(.horizontal, 8)
            .padding(.vertical, 6)
            .background(
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .fill(t.dockBg)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .strokeBorder(Color.white.opacity(0.14), lineWidth: 1)
            )
            .shadow(color: Color.black.opacity(0.32), radius: 16, x: 0, y: 6)
            .frame(maxWidth: 460)
            .padding(.horizontal, 14)
            .padding(.top, 16)
            .padding(.bottom, 6)
        }
        .frame(maxWidth: .infinity)
        .background(
            LinearGradient(
                stops: [
                    .init(color: .clear, location: 0.0),
                    .init(color: t.canvas.opacity(0.88), location: 0.32),
                    .init(color: t.canvas, location: 0.58),
                    .init(color: t.canvas, location: 1.0),
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea(edges: .bottom)
        )
    }

    private func phoneDockButton(symbol: String, label: String, active: Bool, badge: Int, critical: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            ZStack(alignment: .topTrailing) {
                VStack(spacing: 1) {
                    Image(systemName: symbol)
                        .font(.system(size: 16, weight: .semibold))
                        .frame(height: 18)
                    Text(label)
                        .font(.system(size: 10, weight: active ? .bold : .medium))
                        .lineLimit(1)
                }
                .foregroundStyle(active ? Color.black : t.dockInkMuted)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 6)
                .background(
                    RoundedRectangle(cornerRadius: 22, style: .continuous)
                        .fill(active ? t.dockInk : Color.clear)
                )
                .animation(HouseMotion.springColor, value: active)

                if badge > 0 {
                    Circle().fill(critical ? t.alert : (active ? Color(hex: 0xD97706) : t.amber)).overlay(Circle().stroke(active ? t.dockInk : t.dockBg, lineWidth: 1.5)).frame(width: 8, height: 8).offset(x: -4, y: 3)
                }
            }
        }
        .buttonStyle(.plain)
    }

    private var phoneMoreSheet: some View {
        let allowed = app.allowedTabs
        let overflowTabs = Array(allowed.dropFirst(allowed.count > 4 ? 4 : allowed.count))
        let gridTabs = overflowTabs.isEmpty ? allowed : overflowTabs
        let badges = app.tabBadges

        return NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 95, maximum: 130), spacing: 10)], spacing: 10) {
                        ForEach(gridTabs) { tab in
                            let active = app.activeTab == tab
                            Button {
                                Haptics.selection()
                                app.focusedAreaId = nil
                                app.activeTab = tab
                                moreSheetOpen = false
                            } label: {
                                VStack(spacing: 6) {
                                    Image(systemName: tab.symbolName)
                                        .font(.system(size: 20, weight: .semibold))
                                    Text(tab.shortLabel)
                                        .font(WcFont.bodySmSemi)
                                        .lineLimit(1)
                                }
                                .foregroundStyle(active ? Color.white : t.ink)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 14)
                                .background(
                                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                                        .fill(active ? t.accent : t.surface)
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                                        .strokeBorder(t.border, lineWidth: 1)
                                )
                                .overlay(alignment: .topTrailing) {
                                    if let b = badges[tab], b > 0 {
                                        let isCrit = app.criticalTabs.contains(tab)
                                        Text(b > 9 ? "9+" : "\(b)").font(.system(size: 10, weight: .bold)).foregroundStyle(isCrit ? t.onAlert : Color(hex: 0x111315)).padding(.horizontal, 5).frame(minWidth: 18, minHeight: 18).background(Capsule().fill(isCrit ? t.alert : t.amber)).padding(7)
                                    }
                                }
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    VStack(spacing: 8) {
                        Button {
                            moreSheetOpen = false
                            app.showAmbientMode = true
                        } label: {
                            HStack {
                                Image(systemName: "moon.stars.fill")
                                Text("Night Ambient Mode")
                                Spacer()
                            }
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                            .padding(14)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.surface))
                        }
                        .buttonStyle(.plain)

                        Button {
                            moreSheetOpen = false
                            app.showSettings = true
                        } label: {
                            HStack {
                                Image(systemName: "gearshape.fill")
                                Text("Settings & Customize Menu")
                                Spacer()
                            }
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                            .padding(14)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.surface))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(16)
            }
            .background(t.canvas.ignoresSafeArea())
            .navigationTitle("Navigate")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { moreSheetOpen = false }
                }
            }
        }
    }

    // MARK: - iPad 88pt Left Rail

    private var wideRail: some View {
        VStack(spacing: 8) {
            VStack(spacing: 6) {
                ZStack {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(t.accent.opacity(0.18))
                        .frame(width: 44, height: 44)
                    Image(systemName: "house.and.flag.fill")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(t.accent)
                }
                Circle()
                    .fill(linkDotColor)
                    .frame(width: 7, height: 7)
            }
            .padding(.top, 14)
            .padding(.bottom, 4)

            ScrollView(.vertical, showsIndicators: false) {
                let badges = app.tabBadges
                VStack(spacing: 8) {
                    ForEach(app.allowedTabs) { tab in
                        railTile(for: tab, badge: badges[tab] ?? 0)
                    }
                }
                .padding(.vertical, 4)
            }

            Spacer(minLength: 6)

            // Bottom utility rail actions: Ambient Mode & Settings
            railUtilityButton("moon.stars.fill", accessibility: "Night Ambient Mode") {
                app.showAmbientMode = true
            }
            railUtilityButton("gearshape.fill", accessibility: "Settings") {
                app.showSettings = true
            }
            .padding(.bottom, 12)
        }
        .frame(width: 88)
        .frame(maxHeight: .infinity)
        .background(UnevenRoundedRectangle(topTrailingRadius: t.isDark ? 0 : 18, style: .continuous).fill(t.dockBg).ignoresSafeArea(edges: t.isDark ? [.top, .bottom, .leading] : [.bottom, .leading]))
    }

    private func railUtilityButton(_ symbol: String, accessibility: String, action: @escaping () -> Void) -> some View {
        Button {
            Haptics.light()
            action()
        } label: {
            Image(systemName: symbol)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(t.dockInkMuted)
                .frame(width: 48, height: 42)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.white.opacity(0.06)))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibility)
    }

    private func railTile(for tab: ConsoleTab, badge: Int) -> some View {
        let active = app.activeTab == tab && app.focusedAreaId == nil
        return Button {
            Haptics.selection()
            app.focusedAreaId = nil
            app.activeTab = tab
        } label: {
            ZStack(alignment: .topTrailing) {
                VStack(spacing: 4) {
                    Image(systemName: tab.symbolName)
                        .font(.system(size: 19, weight: .semibold))
                    Text(tab.shortLabel)
                        .font(WcFont.micro)
                        .lineLimit(1)
                }
                .foregroundStyle(active ? Color.white : t.dockInkMuted)
                .frame(width: 62, height: 56)
                .background(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .fill(active ? t.accent : Color.white.opacity(0.04))
                )
                .animation(HouseMotion.springColor, value: active)

                if badge > 0 {
                    let isCrit = app.criticalTabs.contains(tab)
                    Text("\(min(badge, 99))").font(.system(size: 9, weight: .bold)).foregroundStyle(isCrit ? t.onAlert : Color(hex: 0x111315)).padding(.horizontal, 5).padding(.vertical, 2).background(Capsule().fill(isCrit ? t.alert : t.amber)).offset(x: 4, y: -4)
                }
            }
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Top Bar

private struct ConsoleTopBar: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.houseMotionLevel) private var motionLevel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let wide: Bool

    private var activeArea: Area? {
        guard let id = app.focusedAreaId else { return nil }
        return app.haState.areas.first(where: { $0.id == id })
    }

    private var activeTimerCount: Int {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        return app.config.entities.sharedTimers.filter {
            !$0.dismissed && ($0.remainingSec(nowMs: nowMs) > 0 || $0.isRinging(nowMs: nowMs))
        }.count
    }

    var body: some View {
        HStack(spacing: 10) {
            if let area = activeArea {
                Button {
                    Haptics.light()
                    app.focusedAreaId = nil
                } label: {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(t.ink)
                        .frame(width: 38, height: 38)
                        .background(Circle().fill(t.surface))
                        .overlay(Circle().strokeBorder(t.border, lineWidth: 1))
                }
                .buttonStyle(.plain)

                VStack(alignment: .leading, spacing: 1) {
                    Text(area.name)
                        .font(WcFont.headlineSm)
                        .foregroundStyle(t.ink)
                        .lineLimit(1)
                    if let floor = area.floor, !floor.isEmpty {
                        Text(floor)
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkMuted)
                    }
                }
            } else {
                VStack(alignment: .leading, spacing: 1) {
                    Text(app.activeTab == .overview ? app.homeName : app.activeTab.shortLabel)
                        .font(WcFont.headlineSm)
                        .foregroundStyle(t.ink)
                        .lineLimit(1)
                    if app.haState.link != .online {
                        HStack(spacing: 5) {
                            Circle()
                                .fill(app.haState.link == .connecting ? t.amber : t.alert)
                                .frame(width: 6, height: 6)
                            Text(app.haState.link == .connecting ? "Connecting…" : "Offline")
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                }
            }

            Spacer(minLength: 6)

            // Weather + indoor temp pill (wide displays)
            if wide, let temp = app.currentWeatherTemp {
                let uPrefs = app.unitPrefs
                let wUnit = EntityResolver.currentWeatherTempUnit(config: app.config, entities: app.visibleEntities)
                Button {
                    Haptics.selection()
                    app.navigateToSpaceKey("weather")
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: DomainHelpers.weatherSymbol(app.currentWeatherCondition))
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(t.amber)
                        Text(HouseUnits.formatEntityTemp(temp, entityUnit: wUnit, prefs: uPrefs, decimals: 0, includeUnit: false))
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.ink)
                        if let indoorC = app.indoorAverageTempC {
                            let inDisp = HouseUnits.formatCanonicalTempC(indoorC, prefs: uPrefs, decimals: 0, includeUnit: false)
                            Text("· In \(inDisp)")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(Capsule().fill(t.surface))
                    .overlay(Capsule().strokeBorder(t.border, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }

            // Live clock on wide displays
            if wide {
                TimelineView(.periodic(from: .now, by: 30)) { ctx in
                    Text(HouseUnits.formatClockHm(Int64(ctx.date.timeIntervalSince1970 * 1000), timeZone: app.haState.homeTimeZone, use12Hour: app.unitPrefs.use12HourClock))
                        .font(WcFont.bodySmSemi)
                        .monospacedDigit()
                        .foregroundStyle(t.inkMuted)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 8)
                        .background(Capsule().fill(t.surface))
                        .overlay(Capsule().strokeBorder(t.border, lineWidth: 1))
                }
            }

            // Assistant, Intercom, Timers, Search quick buttons
            if !app.isRestrictedSession {
                topIconButton("sparkles", tint: t.accent, label: "House Assistant") {
                    app.showAssistant = true
                }
            }
            topIconButton("megaphone.fill", tint: t.ink, label: "Intercom") {
                app.showIntercom = true
            }
            topIconButton(
                "timer",
                tint: activeTimerCount > 0 ? t.amber : t.ink,
                badge: activeTimerCount,
                label: "Timers and Alarms"
            ) {
                app.showTimersAlarms = true
            }
            topIconButton("magnifyingglass", tint: t.ink, label: "Quick Search") {
                app.showQuickSearch = true
            }
        }
        .padding(.horizontal, wide ? 22 : 14)
        .padding(.vertical, 11)
        .background(t.canvas)
    }

    private func topIconButton(
        _ symbol: String,
        tint: Color,
        badge: Int = 0,
        label: String,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            Haptics.light()
            action()
        } label: {
            ZStack(alignment: .topTrailing) {
                Image(systemName: symbol)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(tint)
                    .frame(width: 36, height: 36)
                    .background(Circle().fill(t.surface))
                    .overlay(Circle().strokeBorder(t.border, lineWidth: 1))

                if badge > 0 {
                    Text("\(badge)")
                        .font(.system(size: 9, weight: .bold))
                        .foregroundStyle(Color(hex: 0x111315))
                        .padding(.horizontal, 4)
                        .padding(.vertical, 1)
                        .background(Capsule().fill(t.amber))
                        .offset(x: 3, y: -3)
                }
            }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

private struct HousePulseEdgeAuraView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.houseMotionLevel) private var motionLevel
    let pulse: HousePulseState
    @State private var sweepProgress: CGFloat = 0
    @State private var showDot = false

    private var isStill: Bool { reduceMotion || motionLevel == .still }

    var body: some View {
        let base = Color(hex: pulse.hexRGB)
        Group {
            if pulse == .calm {
                EmptyView()
            } else if isStill {
                if showDot {
                    VStack {
                        HStack {
                            Spacer()
                            Circle()
                                .fill(base)
                                .frame(width: 6, height: 6)
                                .padding(.top, 12)
                                .padding(.trailing, 12)
                        }
                        Spacer()
                    }
                }
            } else if sweepProgress > 0 && sweepProgress < 1 {
                GeometryReader { geo in
                    let w = geo.size.width
                    let alpha = Double(1 - sweepProgress) * 0.85
                    Rectangle()
                        .fill(
                            LinearGradient(
                                colors: [.clear, base.opacity(alpha), .clear],
                                startPoint: UnitPoint(x: max(0, sweepProgress - 0.35), y: 0.5),
                                endPoint: UnitPoint(x: min(1, sweepProgress + 0.08), y: 0.5)
                            )
                        )
                        .frame(width: w, height: 3.5)
                        .frame(maxHeight: .infinity, alignment: .top)
                }
            }
        }
        .ignoresSafeArea()
        .task(id: "\(pulse)-\(isStill)") {
            guard pulse != .calm else {
                sweepProgress = 0
                showDot = false
                return
            }
            if isStill {
                showDot = true
                try? await Task.sleep(nanoseconds: 5_000_000_000)
                if !Task.isCancelled { showDot = false }
            } else {
                sweepProgress = 0.001
                withAnimation(HouseMotion.easeOut(duration: 1.2)) {
                    sweepProgress = 1.0
                }
            }
        }
    }
}

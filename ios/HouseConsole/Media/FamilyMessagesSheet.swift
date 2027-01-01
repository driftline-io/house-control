import SwiftUI
import HouseCore

/// Direct & group Family Messages sheet matching Android `FamilyMessagesUi.kt`.
/// Shares the exact `house-console-family-chat` HA Lovelace storage + `notify.mobile_app_*` push delivery with Android.
struct FamilyMessagesSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var activePeerId: String?; @State private var highlightedMessageId: String?
    @State private var draft = ""
    @State private var sending = false
    @State private var refreshing = false
    @State private var sendError: String?
    @State private var pendingVoiceClip: RecordedVoiceClip?

    private struct ThreadSummary: Identifiable {
        let peerId: String
        let title: String
        let subtitle: String
        let initials: String
        let symbol: String?
        let accent: Color
        let lastMessage: FamilyMessage?
        let unreadCount: Int
        let pushReady: Bool
        let isAway: Bool

        var id: String { peerId }
    }

    private var threads: [ThreadSummary] {
        let people = EntityResolver.people(entities: app.haState.entities)
        let selfId = app.familySenderId
        let msgs = app.familyMessages
        let notify = app.haState.notifyServices
        let isTablet = UIDevice.current.userInterfaceIdiom == .pad
        let devId = app.intercomAudio.deviceId
        let indigo = Color(hex: 0x6366F1)

        var list: [ThreadSummary] = []

        // 1. Everyone (Family Chat)
        let famMsgs = FamilyMessaging.messagesForThread(msgs, selfId: selfId, peerId: FamilyMessaging.familyGroupId)
        let famUnread = FamilyMessaging.unreadCount(
            in: msgs,
            selfId: selfId,
            peerId: FamilyMessaging.familyGroupId,
            lastReadMs: app.familyReadByThread[FamilyMessaging.familyGroupId] ?? 0,
            thisDeviceId: devId,
            isTabletMode: isTablet
        )
        let famPush = !FamilyMessaging.resolveNotifyServices(
            recipientPersonId: FamilyMessaging.familyGroupId,
            senderPersonId: selfId,
            entities: app.haState.entities,
            availableNotifyServices: notify
        ).isEmpty
        list.append(ThreadSummary(
            peerId: FamilyMessaging.familyGroupId,
            title: "Family Chat",
            subtitle: "Everyone (\(max(people.count, 1)))",
            initials: "ALL",
            symbol: "person.3.fill",
            accent: indigo,
            lastMessage: famMsgs.last,
            unreadCount: famUnread,
            pushReady: famPush,
            isAway: false
        ))

        // 2. Home Tablet (on phones)
        if !isTablet {
            let homeKey = FamilyMessaging.threadKey(selfId, FamilyMessaging.homeId)
            let homeMsgs = FamilyMessaging.messagesForThread(msgs, selfId: selfId, peerId: FamilyMessaging.homeId)
            let homeUnread = FamilyMessaging.unreadCount(
                in: msgs,
                selfId: selfId,
                peerId: FamilyMessaging.homeId,
                lastReadMs: app.familyReadByThread[homeKey] ?? 0,
                thisDeviceId: devId,
                isTabletMode: isTablet
            )
            list.append(ThreadSummary(
                peerId: FamilyMessaging.homeId,
                title: "Home Tablet",
                subtitle: "Wall console at home",
                initials: "H",
                symbol: "house.fill",
                accent: t.accent2,
                lastMessage: homeMsgs.last,
                unreadCount: homeUnread,
                pushReady: true,
                isAway: false
            ))
        }

        // 3. Individual family members (excluding self)
        let palette: [Color] = [t.accent, Color(hex: 0x1684C4), Color(hex: 0x119B67), Color(hex: 0xDF840C), Color(hex: 0xCE4D69)]
        let dms: [ThreadSummary] = people.enumerated().compactMap { idx, p in
            if p.id.caseInsensitiveCompare(selfId) == .orderedSame { return nil }
            let key = FamilyMessaging.threadKey(selfId, p.id)
            let dmMsgs = FamilyMessaging.messagesForThread(msgs, selfId: selfId, peerId: p.id)
            let unread = FamilyMessaging.unreadCount(
                in: msgs,
                selfId: selfId,
                peerId: p.id,
                lastReadMs: app.familyReadByThread[key] ?? 0,
                thisDeviceId: devId,
                isTabletMode: isTablet
            )
            let pushReady = !FamilyMessaging.resolveNotifyServices(
                recipientPersonId: p.id,
                senderPersonId: selfId,
                entities: app.haState.entities,
                availableNotifyServices: notify
            ).isEmpty
            let isHome = p.state.caseInsensitiveCompare("home") == .orderedSame
            let sub: String = {
                if isHome { return "Home" }
                if p.state.caseInsensitiveCompare("not_home") == .orderedSame { return "Away" }
                return p.state.capitalized
            }()
            let initials = p.name.split(separator: " ").prefix(2).compactMap { $0.first.map { String($0).uppercased() } }.joined()
            return ThreadSummary(
                peerId: p.id,
                title: p.name,
                subtitle: sub,
                initials: initials.isEmpty ? "F" : initials,
                symbol: nil,
                accent: palette[idx % palette.count],
                lastMessage: dmMsgs.last,
                unreadCount: unread,
                pushReady: pushReady,
                isAway: !isHome
            )
        }
        .sorted { lhs, rhs in
            if (lhs.unreadCount > 0) != (rhs.unreadCount > 0) { return lhs.unreadCount > 0 }
            let lts = lhs.lastMessage?.ts ?? 0
            let rts = rhs.lastMessage?.ts ?? 0
            if lts != rts { return lts > rts }
            return lhs.title.localizedCaseInsensitiveCompare(rhs.title) == .orderedAscending
        }

        list.append(contentsOf: dms)
        return list
    }

    private var activeThread: ThreadSummary? {
        guard let peer = activePeerId else { return nil }
        return threads.first { $0.peerId.caseInsensitiveCompare(peer) == .orderedSame } ?? threads.first { $0.unreadCount > 0 }
    }

    private func consumePendingChatTarget() {
        guard let target = app.familyChatInitialPeerId else { return }
        let focusId = app.familyChatFocusMessageId
        activePeerId = target; highlightedMessageId = focusId
        app.familyChatInitialPeerId = nil; app.familyChatFocusMessageId = nil
        if let focusId { Task { try? await Task.sleep(for: .milliseconds(2400)); if highlightedMessageId == focusId { highlightedMessageId = nil } } }
    }

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                if let thread = activeThread {
                    chatThreadView(thread)
                } else {
                    conversationListView
                }
            }
            .navigationTitle(activeThread?.title ?? "Family Messages")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if activeThread != nil {
                    ToolbarItem(placement: .topBarLeading) {
                        Button {
                            activePeerId = nil
                            sendError = nil
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: "chevron.left")
                                Text("Chats")
                            }
                            .font(WcFont.bodySmSemi)
                        }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    HStack(spacing: 12) {
                        Button {
                            Task {
                                refreshing = true
                                await app.refreshFamilyMessages()
                                refreshing = false
                            }
                        } label: {
                            if refreshing {
                                ProgressView().controlSize(.small)
                            } else {
                                Image(systemName: "arrow.clockwise")
                            }
                        }
                        Button("Done") { dismiss() }
                            .font(WcFont.bodySmSemi)
                    }
                }
            }
            .onAppear { consumePendingChatTarget() }
            .onChange(of: app.familyChatInitialPeerId) { _, _ in consumePendingChatTarget() }
            .onDisappear {
                app.intercomAudio.cancelRecording()
                app.intercomAudio.stopPlayback()
            }
            .task {
                await app.refreshFamilyMessages()
            }
        }
    }

    // MARK: - Conversation List

    private var conversationListView: some View {
        ScrollView {
            VStack(spacing: 10) {
                ForEach(threads) { thread in
                    Button {
                        Haptics.selection()
                        activePeerId = thread.peerId
                    } label: {
                        WcCard(padding: 14) {
                            HStack(spacing: 12) {
                                ZStack {
                                    Circle()
                                        .fill(thread.accent.opacity(0.18))
                                        .frame(width: 42, height: 42)
                                        .overlay(Circle().strokeBorder(thread.accent, lineWidth: 1.5))
                                    if let sym = thread.symbol {
                                        Image(systemName: sym)
                                            .font(.system(size: 17, weight: .semibold))
                                            .foregroundStyle(thread.accent)
                                    } else {
                                        Text(thread.initials)
                                            .font(WcFont.bodySmSemi)
                                            .foregroundStyle(thread.accent)
                                    }
                                }
                                VStack(alignment: .leading, spacing: 3) {
                                    HStack {
                                        Text(thread.title)
                                            .font(WcFont.bodySmSemi)
                                            .foregroundStyle(t.ink)
                                            .lineLimit(1)
                                        Spacer(minLength: 6)
                                        if let last = thread.lastMessage {
                                            Text(Date(timeIntervalSince1970: Double(last.ts) / 1000.0), format: .dateTime.hour().minute())
                                                .font(WcFont.micro)
                                                .foregroundStyle(thread.unreadCount > 0 ? t.accent : t.inkDim)
                                                .lineLimit(1)
                                                .fixedSize(horizontal: true, vertical: false)
                                        }
                                    }
                                    HStack {
                                        Text(previewLine(for: thread))
                                            .font(WcFont.bodySm)
                                            .foregroundStyle(thread.unreadCount > 0 ? t.ink : t.inkMuted)
                                            .lineLimit(1)
                                        Spacer(minLength: 6)
                                        if thread.unreadCount > 0 {
                                            Text("\(thread.unreadCount)")
                                                .font(.system(size: 11, weight: .bold))
                                                .foregroundStyle(.white)
                                                .lineLimit(1)
                                                .fixedSize(horizontal: true, vertical: false)
                                                .padding(.horizontal, 7)
                                                .padding(.vertical, 2)
                                                .background(Capsule().fill(t.accent))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(16)
        }
    }

    private func previewLine(for thread: ThreadSummary) -> String {
        guard let last = thread.lastMessage else { return thread.subtitle }
        let body = last.isVoiceNote ? "🎤 \(last.text.isEmpty ? FamilyMessaging.voiceNoteSummaryText(durationSec: last.audioDurationSec) : last.text)" : last.text
        let mine = last.senderPersonId.caseInsensitiveCompare(app.familySenderId) == .orderedSame
        if mine { return "You: \(body)" }
        if thread.peerId == FamilyMessaging.familyGroupId {
            let first = last.senderName.split(separator: " ").first.map(String.init) ?? last.senderName
            return "\(first): \(body)"
        }
        return body
    }

    // MARK: - Chat Thread

    private func chatThreadView(_ thread: ThreadSummary) -> some View {
        let msgs = FamilyMessaging.messagesForThread(app.familyMessages, selfId: app.familySenderId, peerId: thread.peerId)
        let threadKey = FamilyMessaging.threadKey(app.familySenderId, thread.peerId)
        let quickChips = FamilyMessaging.quickMessages(for: thread.peerId, isAway: thread.isAway)

        return VStack(spacing: 10) {
            HStack(spacing: 8) {
                Text(thread.subtitle)
                    .font(WcFont.micro)
                    .foregroundStyle(t.inkMuted)
                    .lineLimit(1)
                if thread.peerId != FamilyMessaging.homeId {
                    StatusBadge(
                        text: thread.pushReady ? "PUSH READY" : "IN-APP",
                        color: thread.pushReady ? t.accent2 : t.inkDim
                    )
                }
                Spacer(minLength: 4)
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)

            ScrollViewReader { proxy in
                ScrollView {
                    if msgs.isEmpty {
                        VStack(spacing: 8) {
                            Image(systemName: "bubble.left.and.bubble.right")
                                .font(.system(size: 28))
                                .foregroundStyle(t.inkDim)
                            Text("Start a chat with \(thread.title)")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.ink)
                                .multilineTextAlignment(.center)
                            Text("Messages sync across every House Control device and push straight to their phone.")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                                .multilineTextAlignment(.center)
                        }
                        .padding(32)
                        .frame(maxWidth: .infinity)
                    } else {
                        LazyVStack(spacing: 8) {
                            ForEach(msgs) { msg in
                                let isMine = msg.senderPersonId.caseInsensitiveCompare(app.familySenderId) == .orderedSame
                                    || (!app.intercomAudio.deviceId.isEmpty && msg.senderDeviceId == app.intercomAudio.deviceId)
                                HStack {
                                    if isMine { Spacer(minLength: 44) }
                                    VStack(alignment: isMine ? .trailing : .leading, spacing: 3) {
                                        if !isMine && thread.peerId == FamilyMessaging.familyGroupId {
                                            Text(msg.senderName)
                                                .font(WcFont.micro)
                                                .foregroundStyle(t.inkMuted)
                                                .padding(.leading, 4)
                                        }
                                        if msg.isVoiceNote {
                                            let isPlayingThis = app.intercomAudio.activePlaybackKey == msg.id
                                            let bars = msg.audioWaveform.isEmpty
                                                ? IntercomAudioEngine.resampleWaveform([], targetBars: 18)
                                                : Array(msg.audioWaveform.prefix(18))
                                            Button {
                                                Task { await app.playFamilyVoiceNote(msg) }
                                            } label: {
                                                HStack(spacing: 10) {
                                                    Image(systemName: isPlayingThis ? "stop.fill" : "play.fill")
                                                        .font(.system(size: 14, weight: .bold))
                                                        .foregroundStyle(isMine ? .white : t.accent)
                                                        .frame(width: 32, height: 32)
                                                        .background(Circle().fill(isMine ? Color.white.opacity(0.22) : t.accent.opacity(0.16)))
                                                    VStack(alignment: .leading, spacing: 3) {
                                                        HStack(spacing: 2) {
                                                            ForEach(Array(bars.enumerated()), id: \.offset) { idx, bar in
                                                                let frac = Double(idx + 1) / Double(max(1, bars.count))
                                                                let filled = isPlayingThis && frac <= app.intercomAudio.playbackProgress
                                                                Capsule()
                                                                    .fill(filled ? (isMine ? .white : t.accent) : (isMine ? Color.white.opacity(0.4) : t.accent.opacity(0.32)))
                                                                    .frame(width: 3, height: max(4, CGFloat(bar) * 0.18))
                                                            }
                                                        }
                                                        .frame(height: 18)
                                                        Text(String(format: "%d:%02d · %@", max(1, msg.audioDurationSec) / 60, max(1, msg.audioDurationSec) % 60, isPlayingThis ? "Playing…" : "Voice note"))
                                                            .font(.system(size: 10, weight: .medium))
                                                            .foregroundStyle(isMine ? Color.white.opacity(0.85) : t.inkMuted)
                                                    }
                                                }
                                                .padding(.horizontal, 12)
                                                .padding(.vertical, 9)
                                                .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(isMine ? t.accent : t.surface))
                                                .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(msg.id == highlightedMessageId ? t.amber : (isMine ? Color.clear : t.border), lineWidth: msg.id == highlightedMessageId ? 2 : 1))
                                            }
                                            .buttonStyle(.plain)
                                        } else {
                                            Text(msg.text)
                                                .font(WcFont.body)
                                                .foregroundStyle(isMine ? .white : t.ink)
                                                .padding(.horizontal, 13)
                                                .padding(.vertical, 9)
                                                .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(isMine ? t.accent : t.surface))
                                                .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(msg.id == highlightedMessageId ? t.amber : (isMine ? Color.clear : t.border), lineWidth: msg.id == highlightedMessageId ? 2 : 1))
                                        }
                                        HStack(spacing: 4) {
                                            Text(Date(timeIntervalSince1970: Double(msg.ts) / 1000.0), format: .dateTime.hour().minute())
                                                .font(.system(size: 10))
                                                .foregroundStyle(t.inkDim)
                                            if isMine && msg.pushSent {
                                                Text("· Push sent")
                                                    .font(.system(size: 10))
                                                    .foregroundStyle(t.accent2)
                                            }
                                        }
                                        .padding(.horizontal, 4)
                                    }
                                    if !isMine { Spacer(minLength: 44) }
                                }
                                .id(msg.id)
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 8)
                    }
                }
                .onChange(of: msgs.last?.id) { _, lastId in
                    if let lastId {
                        withAnimation { proxy.scrollTo(lastId, anchor: .bottom) }
                    }
                    let ts = max(Int64(Date().timeIntervalSince1970 * 1000), msgs.last?.ts ?? 0)
                    app.markFamilyThreadRead(threadKey, at: ts)
                }
                .onAppear {
                    if let targetId = highlightedMessageId ?? msgs.last?.id { proxy.scrollTo(targetId, anchor: highlightedMessageId != nil ? .center : .bottom) }
                    app.markFamilyThreadRead(threadKey, at: max(Int64(Date().timeIntervalSince1970 * 1000), msgs.last?.ts ?? 0))
                }
            }

            // Quick message chips
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(quickChips, id: \.self) { chip in
                        WcChip(chip) {
                            send(chip, to: thread)
                        }
                        .disabled(sending)
                    }
                }
                .padding(.horizontal, 16)
            }

            if let err = sendError {
                Text(err)
                    .font(WcFont.micro)
                    .foregroundStyle(t.alert)
                    .padding(.horizontal, 16)
            }

            // Composer (text + voice note recorder with preview)
            if app.intercomAudio.isRecording {
                HStack(spacing: 10) {
                    Button {
                        app.intercomAudio.cancelRecording()
                    } label: {
                        Image(systemName: "xmark")
                            .foregroundStyle(t.inkMuted)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(t.surface))
                    }
                    .buttonStyle(.plain)

                    Circle().fill(t.alert).frame(width: 8, height: 8)
                    Text(String(format: "%d:%02d", Int(app.intercomAudio.recordingSeconds) / 60, Int(app.intercomAudio.recordingSeconds) % 60))
                        .font(WcFont.bodySmSemi)
                        .monospacedDigit()
                        .foregroundStyle(t.alert)
                    Spacer()

                    Button {
                        pendingVoiceClip = app.intercomAudio.stopRecordingClip()
                    } label: {
                        Image(systemName: "stop.fill")
                            .foregroundStyle(t.ink)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(t.surface))
                    }
                    .buttonStyle(.plain)

                    Button {
                        if let clip = app.intercomAudio.stopRecordingClip() {
                            sendVoice(clip, to: thread)
                        }
                    } label: {
                        Image(systemName: "arrow.up")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(width: 38, height: 38)
                            .background(Circle().fill(t.alert))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(t.alert.opacity(0.14)))
                .padding(.horizontal, 16)
                .padding(.bottom, 12)
            } else if let clip = pendingVoiceClip {
                let isPrev = app.intercomAudio.activePlaybackKey == "ios_chat_preview"
                HStack(spacing: 10) {
                    Button {
                        if isPrev { app.intercomAudio.stopPlayback() }
                        pendingVoiceClip = nil
                    } label: {
                        Image(systemName: "trash")
                            .foregroundStyle(t.inkMuted)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(t.surface))
                    }
                    .buttonStyle(.plain)

                    Button {
                        if isPrev { app.intercomAudio.stopPlayback() }
                        else { app.intercomAudio.playLocalData(clip.data, key: "ios_chat_preview", fileExtension: clip.fileExtension) }
                    } label: {
                        Image(systemName: isPrev ? "stop.fill" : "play.fill")
                            .foregroundStyle(.white)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(t.accent))
                    }
                    .buttonStyle(.plain)

                    Text("Voice note (\(clip.durationSec)s)")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.ink)
                        .lineLimit(1)
                    Spacer()

                    Button {
                        sendVoice(clip, to: thread)
                    } label: {
                        Image(systemName: "arrow.up")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(width: 38, height: 38)
                            .background(Circle().fill(t.accent))
                    }
                    .buttonStyle(.plain)
                    .disabled(sending)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(t.accent.opacity(0.12)))
                .padding(.horizontal, 16)
                .padding(.bottom, 12)
            } else {
                HStack(spacing: 8) {
                    TextField("Message \(thread.title)…", text: $draft)
                        .font(WcFont.body)
                        .foregroundStyle(t.ink)
                        .padding(11)
                        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(t.surface))
                        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                        .onSubmit { send(draft, to: thread) }

                    let hasText = !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    if sending {
                        ProgressView()
                            .tint(.white)
                            .frame(width: 42, height: 42)
                            .background(Circle().fill(t.accent.opacity(0.75)))
                    } else if hasText {
                        Button {
                            send(draft, to: thread)
                        } label: {
                            Image(systemName: "arrow.up")
                                .font(.system(size: 16, weight: .bold))
                                .foregroundStyle(.white)
                                .frame(width: 42, height: 42)
                                .background(Circle().fill(t.accent))
                        }
                        .buttonStyle(.plain)
                    } else {
                        Button {
                            Haptics.medium()
                            Task {
                                _ = await app.intercomAudio.startRecording { clip in
                                    pendingVoiceClip = clip
                                }
                            }
                        } label: {
                            Image(systemName: "mic.fill")
                                .font(.system(size: 17, weight: .semibold))
                                .foregroundStyle(.white)
                                .frame(width: 42, height: 42)
                                .background(Circle().fill(t.accent))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 12)
            }
        }
    }

    private func sendVoice(_ clip: RecordedVoiceClip, to thread: ThreadSummary) {
        guard !sending else { return }
        app.intercomAudio.stopPlayback()
        pendingVoiceClip = nil
        sending = true
        sendError = nil
        Task {
            do {
                let sent = try await app.sendFamilyVoiceMessage(to: thread.peerId, recipientName: thread.title, clip: clip)
                app.markFamilyThreadRead(sent.threadKey, at: sent.ts)
                Haptics.light()
            } catch {
                sendError = error.localizedDescription
                Haptics.warning()
            }
            sending = false
        }
    }

    private func send(_ text: String, to thread: ThreadSummary) {
        let clean = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, !sending else { return }
        sending = true
        sendError = nil
        let wasDraft = text == draft
        Task {
            do {
                let sent = try await app.sendFamilyMessage(to: thread.peerId, recipientName: thread.title, text: clean)
                if wasDraft { draft = "" }
                app.markFamilyThreadRead(sent.threadKey, at: sent.ts)
                Haptics.light()
            } catch {
                sendError = error.localizedDescription
                Haptics.warning()
            }
            sending = false
        }
    }
}

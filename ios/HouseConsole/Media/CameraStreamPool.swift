import SwiftUI
import UIKit
import WebKit
import AVFoundation
import Observation
import HouseCore

/// Warm 90-second WebRTC `WKWebView` camera stream pool matching Android `CameraStreamPool.kt`.
/// Keeps WebRTC sessions warm across sheet expansion & tab switches to avoid Google Nest SDM
/// `GenerateWebRtcStream` per-minute rate limits and make fullscreen expansion instantaneous.
@MainActor
final class CameraStreamPool {
    static let shared = CameraStreamPool()

    private static let warmGraceNs: UInt64 = 25_000_000_000
    private static let maxWarmEntries = 2
    private var streams: [String: PooledCameraStream] = [:]
    private let offerGuard = CoreCameraWebRtcGuard()
    private let navGuard = StrictLocalNavigationDelegate()
    private let twoWayUiDelegate = TwoWayAudioUIDelegate()

    private init() {}

    private final class TwoWayAudioUIDelegate: NSObject, WKUIDelegate {
        @available(iOS 15.0, *)
        func webView(
            _ webView: WKWebView,
            requestMediaCapturePermissionFor origin: WKSecurityOrigin,
            initiatedByFrame frame: WKFrameInfo,
            type: WKMediaCaptureType,
            decisionHandler: @escaping (WKPermissionDecision) -> Void
        ) {
            if origin.protocol == "https", origin.host == "localhost", type == .microphone {
                decisionHandler(.grant)
            } else {
                decisionHandler(.deny)
            }
        }
    }

    private final class StrictLocalNavigationDelegate: NSObject, WKNavigationDelegate {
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
            if str == "about:blank" || (url.scheme?.lowercased() == "https" && url.host?.lowercased() == "localhost") {
                decisionHandler(.allow)
            } else {
                decisionHandler(.cancel)
            }
        }
    }

    @MainActor
    @Observable
    final class PooledCameraStream {
        let poolKey: String
        let entityId: String
        let ha: HaSocket
        let webView: WKWebView
        let twoWayAudio: Bool
        var isLive: Bool = false
        var errorMessage: String?
        var twoWaySupported: Bool?
        var subId: Int?
        var attachedCount: Int = 0
        var detachedAt: Date?
        var releaseTask: Task<Void, Never>?
        var workTasks: [UUID: Task<Void, Never>] = [:]
        var disposed: Bool = false

        init(poolKey: String, entityId: String, ha: HaSocket, webView: WKWebView, twoWayAudio: Bool = false) {
            self.poolKey = poolKey
            self.entityId = entityId
            self.ha = ha
            self.webView = webView
            self.twoWayAudio = twoWayAudio
        }
    }

    func acquire(
        entityId: String,
        ha: HaSocket,
        startDelayMs: UInt64 = 0,
        forceFresh: Bool = false,
        twoWayAudio: Bool = false
    ) -> PooledCameraStream {
        let key = twoWayAudio ? "\(entityId)#2way" : entityId
        if !forceFresh, !twoWayAudio, let existing = streams[key], !existing.disposed, existing.errorMessage == nil, existing.ha === ha {
            existing.releaseTask?.cancel()
            existing.releaseTask = nil
            existing.detachedAt = nil
            existing.attachedCount += 1
            return existing
        }
        if streams[key] != nil {
            destroyEntry(key)
        }

        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        let contentController = WKUserContentController()
        config.userContentController = contentController

        let wv = WKWebView(frame: .zero, configuration: config)
        wv.navigationDelegate = navGuard
        if twoWayAudio {
            wv.uiDelegate = twoWayUiDelegate
        }
        wv.isOpaque = true
        wv.backgroundColor = UIColor(red: 0x0B / 255.0, green: 0x0F / 255.0, blue: 0x17 / 255.0, alpha: 1.0)
        wv.scrollView.isScrollEnabled = false

        let entry = PooledCameraStream(poolKey: key, entityId: entityId, ha: ha, webView: wv, twoWayAudio: twoWayAudio)
        entry.attachedCount = 1

        let handler = BridgeHandler { [weak self, weak entry] body in
            guard let self, let entry, !entry.disposed else { return }
            self.handleBridgeMessage(body, entry: entry, startDelayMs: startDelayMs)
        }
        contentController.add(handler, name: "haBridge")

        streams[key] = entry
        wv.loadHTMLString(Self.webrtcPlayerHTML, baseURL: URL(string: "https://localhost/"))
        return entry
    }

    func release(_ stream: PooledCameraStream) {
        stream.attachedCount = max(0, stream.attachedCount - 1)
        guard stream.attachedCount == 0, !stream.disposed else { return }
        stream.webView.evaluateJavaScript("window.setMuted && window.setMuted(true); window.setMicMuted && window.setMicMuted(true);", completionHandler: nil)

        if stream.twoWayAudio || stream.errorMessage != nil {
            destroyEntry(stream.poolKey)
            return
        }
        stream.detachedAt = Date()
        stream.releaseTask?.cancel()
        stream.releaseTask = Task { [weak self, weak stream] in
            try? await Task.sleep(nanoseconds: Self.warmGraceNs)
            guard !Task.isCancelled, let self, let stream else { return }
            if stream.attachedCount == 0 && !stream.disposed {
                self.destroyEntry(stream.poolKey)
            }
        }
        trimWarmEntries()
    }

    private func trimWarmEntries() {
        let detached = streams.values
            .filter { $0.attachedCount == 0 && !$0.disposed }
            .sorted { ($0.detachedAt ?? .distantPast) < ($1.detachedAt ?? .distantPast) }
        let excess = detached.count - Self.maxWarmEntries
        guard excess > 0 else { return }
        for entry in detached.prefix(excess) {
            destroyEntry(entry.poolKey)
        }
    }

    func invalidate(_ entityId: String) {
        destroyEntry(entityId)
        destroyEntry("\(entityId)#2way")
    }

    func releaseAllDetached() {
        let detachedIds = streams.values.filter { $0.attachedCount == 0 }.map(\.poolKey)
        for id in detachedIds {
            destroyEntry(id)
        }
    }

    func releaseAll() {
        offerGuard.reset()
        for id in Array(streams.keys) { destroyEntry(id) }
    }
    private func destroyEntry(_ entityId: String) {
        guard let entry = streams.removeValue(forKey: entityId), !entry.disposed else { return }
        entry.disposed = true; offerGuard.releaseInFlight(entityId: entry.entityId)
        entry.releaseTask?.cancel(); entry.releaseTask = nil
        for task in entry.workTasks.values { task.cancel() }; entry.workTasks.removeAll()

        if let subId = entry.subId {
            entry.subId = nil
            let ha = entry.ha
            Task { await ha.unsubscribeWebRtc(subId: subId) }
        }

        let wv = entry.webView
        wv.stopLoading()
        wv.navigationDelegate = nil
        wv.uiDelegate = nil
        wv.configuration.userContentController.removeScriptMessageHandler(forName: "haBridge")
        wv.removeFromSuperview()
        wv.evaluateJavaScript("window.stopStream && window.stopStream();") { _, _ in
            Task { @MainActor in
                wv.loadHTMLString("", baseURL: nil)
            }
        }
    }

    private func handleBridgeMessage(_ body: [String: Any], entry: PooledCameraStream, startDelayMs: UInt64) {
        guard let type = body["type"] as? String else { return }
        switch type {
        case "start":
            let taskId = UUID()
            let t = Task { [weak entry] in
                defer { Task { @MainActor [weak entry] in entry?.workTasks.removeValue(forKey: taskId) } }
                if startDelayMs > 0 {
                    try? await Task.sleep(nanoseconds: startDelayMs * 1_000_000)
                }
                guard let entry, !entry.disposed, !Task.isCancelled else { return }
                let cfg = await entry.ha.cameraWebRtcClientConfig(entityId: entry.entityId)
                guard !entry.disposed else { return }
                entry.webView.evaluateJavaScript("window.initPeer(\(cfg), \(entry.twoWayAudio ? "true" : "false"));", completionHandler: nil)
            }
            entry.workTasks[taskId] = t

        case "offer":
            guard let sdp = body["sdp"] as? String else { return }
            let decision = offerGuard.tryAcquireOffer(entityId: entry.entityId)
            guard decision.allowed else {
                if entry.twoWayAudio { entry.twoWaySupported = false }
                entry.isLive = false; entry.errorMessage = decision.reason ?? "burst_guard"; return
            }
            let taskId = UUID(); let guardRef = offerGuard; let entityId = entry.entityId
            let t = Task { [weak entry] in
                defer { Task { @MainActor [weak entry] in entry?.workTasks.removeValue(forKey: taskId) } }
                guard let entry, !entry.disposed else { guardRef.releaseInFlight(entityId: entityId); return }
                do {
                    let subId = try await entry.ha.startWebRtcOffer(entityId: entry.entityId, offerSdp: sdp) { ev in
                        let evType = ev["type"]?.stringValue ?? ""
                        if evType == "answer" { guardRef.recordOfferFinished(entityId: entry.entityId, succeeded: true) }
                        else if evType == "error" { guardRef.recordOfferFinished(entityId: entry.entityId, succeeded: false, errorMessage: ev["message"]?.stringValue ?? ev["code"]?.stringValue) }
                        let evJson = (try? JSONValue.object(ev).encodedString()) ?? "{}"
                        Task { @MainActor [weak entry] in guard let entry, !entry.disposed else { return }; entry.webView.evaluateJavaScript("window.onHaEvent(\(evJson));", completionHandler: nil) }
                    }
                    if entry.disposed { guardRef.releaseInFlight(entityId: entry.entityId); await entry.ha.unsubscribeWebRtc(subId: subId) } else { entry.subId = subId }
                } catch {
                    guardRef.recordOfferFinished(entityId: entry.entityId, succeeded: false, errorMessage: error.localizedDescription)
                    if !entry.disposed { if entry.twoWayAudio { entry.twoWaySupported = false }; entry.isLive = false; entry.errorMessage = error.localizedDescription }
                }
            }
            entry.workTasks[taskId] = t
        case "candidate":
            guard let sessionId = body["sessionId"] as? String, let candJson = body["candidate"] as? String else { return }
            let taskId = UUID()
            let t = Task { [weak entry] in
                defer { Task { @MainActor [weak entry] in entry?.workTasks.removeValue(forKey: taskId) } }
                guard let entry, !entry.disposed else { return }
                await entry.ha.sendWebRtcCandidate(entityId: entry.entityId, sessionId: sessionId, candidateJson: candJson)
            }
            entry.workTasks[taskId] = t
        case "live":
            offerGuard.recordOfferFinished(entityId: entry.entityId, succeeded: true)
            entry.errorMessage = nil; entry.isLive = true

        case "twoWay":
            if let supported = body["supported"] as? Bool {
                entry.twoWaySupported = supported
            }

        case "error":
            if entry.twoWayAudio { entry.twoWaySupported = false }
            entry.isLive = false
            entry.errorMessage = (body["message"] as? String) ?? "WebRTC stream failed"

        default:
            break
        }
    }

    private final class BridgeHandler: NSObject, WKScriptMessageHandler {
        private let onMessage: @MainActor ([String: Any]) -> Void

        init(onMessage: @escaping @MainActor ([String: Any]) -> Void) {
            self.onMessage = onMessage
        }

        func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
            let origin = message.frameInfo.securityOrigin
            guard message.frameInfo.isMainFrame,
                  origin.protocol.lowercased() == "https",
                  origin.host.lowercased() == "localhost",
                  let dict = message.body as? [String: Any] else {
                return
            }
            onMessage(dict)
        }
    }

    private static let webrtcPlayerHTML = """
    <!doctype html>
    <html>
    <head>
    <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; media-src mediastream: blob:; connect-src https://localhost stun: turn: turns:;">
    <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
    <style>
      html, body { margin:0; padding:0; width:100%; height:100%; background:#0B0F17; overflow:hidden; }
      video { width:100%; height:100%; object-fit:cover; background:#0B0F17; }
    </style>
    </head>
    <body>
    <video id="v" autoplay playsinline muted></video>
    <script>
    const post = (obj) => { try { window.webkit.messageHandlers.haBridge.postMessage(obj); } catch (e) {} };
    let pc = null, sessionId = null, remoteReady = false, localStream = null, wantedTwoWay = false, connectTimer = null, isReady = false, lastOfferSdp = '';
    let desiredMuted = true, desiredMicMuted = true;
    const localQueue = [], remoteQueue = [];
    const remoteStream = new MediaStream();
    const v = document.getElementById('v');
    const clearConnectTimer = () => { if (connectTimer) { clearTimeout(connectTimer); connectTimer = null; } };
    const toIceCand = (c) => (c && (c.sdpMid || c.sdpMLineIndex != null)) ? new RTCIceCandidate(c) : new RTCIceCandidate({ candidate: c.candidate, sdpMid: '0' });
    const sdpDir = (sdp, kind) => {
      let inSec = false;
      for (const line of (sdp || '').split(/\r?\n/)) {
        if (line.startsWith('m=')) inSec = line.startsWith('m=' + kind);
        else if (inSec && /^a=(sendrecv|sendonly|recvonly|inactive)/.test(line)) return line.slice(2).trim();
      }
      return null;
    };
    const fixSdpAnswer = (offerSdp, answerSdp) => {
      const fixV = sdpDir(offerSdp, 'video') === 'recvonly', fixA = sdpDir(offerSdp, 'audio') === 'recvonly';
      let cur = '', idx = 1;
      return (answerSdp || '').split(/\r?\n/).map((line) => {
        if (line.startsWith('m=')) cur = line.startsWith('m=video') ? 'video' : (line.startsWith('m=audio') ? 'audio' : '');
        else if (((cur === 'video' && fixV) || (cur === 'audio' && fixA)) && line.startsWith('a=sendrecv')) return line.replace('a=sendrecv', 'a=sendonly');
        return line.startsWith('a=candidate: ') ? line.replace('a=candidate: ', 'a=candidate:' + (idx++) + ' ') : line;
      }).join('\r\n');
    };
    const applyDesiredMute = () => {
      v.muted = desiredMuted; v.volume = desiredMuted ? 0.0 : 1.0;
      remoteStream.getAudioTracks().forEach((tr) => { tr.enabled = !desiredMuted; });
      if (localStream) localStream.getAudioTracks().forEach((tr) => { tr.enabled = !desiredMicMuted; });
    };
    const markLive = () => { if (isReady) return; isReady = true; clearConnectTimer(); applyDesiredMute(); post({ type: 'live' }); };
    v.addEventListener('playing', markLive); v.addEventListener('loadeddata', markLive); v.addEventListener('canplay', markLive);
    v.addEventListener('loadedmetadata', () => { if (v.videoWidth > 0 && v.videoHeight > 0) markLive(); });
    v.addEventListener('resize', () => { if (v.videoWidth > 0 && v.videoHeight > 0) markLive(); });
    window.setMuted = (m) => { desiredMuted = !!m; applyDesiredMute(); if (!desiredMuted) v.play().catch(() => {}); };
    window.setMicMuted = (m) => { desiredMicMuted = !!m; applyDesiredMute(); };
    window.stopStream = () => {
      clearConnectTimer(); isReady = false;
      try { if (localStream) { localStream.getTracks().forEach((tr) => tr.stop()); localStream = null; } } catch (e) {}
      try { if (pc) { pc.close(); pc = null; } } catch (e) {}
      try { remoteStream.getTracks().forEach((tr) => remoteStream.removeTrack(tr)); v.srcObject = null; } catch (e) {}
    };
    window.initPeer = async (res, enableTwoWay) => {
      try {
        isReady = false; wantedTwoWay = !!enableTwoWay;
        const cfg = (res && res.configuration && Array.isArray(res.configuration.iceServers) && res.configuration.iceServers.length > 0)
          ? res.configuration : { iceServers: [{ urls: 'stun:stun.home-assistant.io:3478' }, { urls: 'stun:stun.l.google.com:19302' }] };
        pc = new RTCPeerConnection(cfg); clearConnectTimer();
        connectTimer = setTimeout(() => { if (!isReady) post({ type: 'error', message: 'connect_timeout' }); }, 18000);
        let addedMic = false;
        if (wantedTwoWay && navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {
          try {
            localStream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true }, video: false });
            const micTracks = localStream.getAudioTracks();
            if (micTracks.length > 0) { micTracks.forEach((tr) => { tr.enabled = !desiredMicMuted; }); pc.addTransceiver(micTracks[0], { direction: 'sendrecv', streams: [localStream] }); addedMic = true; }
          } catch (_) { post({ type: 'twoWay', supported: false }); }
        }
        if (!addedMic) { pc.addTransceiver('audio', { direction: 'recvonly' }); if (wantedTwoWay) post({ type: 'twoWay', supported: false }); }
        pc.addTransceiver('video', { direction: 'recvonly' });
        if (res && res.dataChannel) pc.createDataChannel(res.dataChannel);
        pc.ontrack = (ev) => {
          if (ev.track && !remoteStream.getTracks().some((t) => t.id === ev.track.id)) remoteStream.addTrack(ev.track);
          if (ev.track && ev.track.kind === 'video') {
            ev.track.onunmute = () => { v.play().catch(() => {}); };
            if (typeof v.requestVideoFrameCallback === 'function') v.requestVideoFrameCallback(() => markLive());
          }
          applyDesiredMute(); if (v.srcObject !== remoteStream) v.srcObject = remoteStream; v.play().catch(() => {});
        };
        pc.onicecandidate = (ev) => {
          if (!ev.candidate) return;
          const c = JSON.stringify(ev.candidate.toJSON ? ev.candidate.toJSON() : ev.candidate);
          if (sessionId) post({ type: 'candidate', sessionId, candidate: c }); else localQueue.push(c);
        };
        pc.oniceconnectionstatechange = () => {
          if (!pc) return;
          if (pc.iceConnectionState === 'connected' || pc.iceConnectionState === 'completed') v.play().catch(() => {});
          else if (pc.iceConnectionState === 'failed' || pc.iceConnectionState === 'closed') post({ type: 'error', message: 'ice:' + pc.iceConnectionState });
        };
        pc.onconnectionstatechange = () => { if (pc && (pc.connectionState === 'failed' || pc.connectionState === 'closed')) post({ type: 'error', message: 'conn:' + pc.connectionState }); };
        const offer = await pc.createOffer({ offerToReceiveAudio: true, offerToReceiveVideo: true }); await pc.setLocalDescription(offer);
        let extraCands = '';
        while (localQueue.length) {
          try { const parsed = JSON.parse(localQueue.shift()); if (parsed && parsed.candidate) extraCands += 'a=' + parsed.candidate + '\r\n'; } catch (_) {}
        }
        const finalSdp = (offer.sdp || '') + extraCands;
        lastOfferSdp = finalSdp; post({ type: 'offer', sdp: finalSdp });
      } catch (e) { post({ type: 'error', message: String(e && e.message || e) }); }
    };
    window.onHaEvent = async (ev) => {
      try {
        if (!pc || !ev) return;
        if (ev.type === 'session' && ev.session_id) {
          sessionId = ev.session_id;
          while (localQueue.length) post({ type: 'candidate', sessionId, candidate: localQueue.shift() });
        } else if (ev.type === 'answer' && ev.answer) {
          const fixedSdp = fixSdpAnswer(lastOfferSdp, ev.answer);
          await pc.setRemoteDescription({ type: 'answer', sdp: fixedSdp }); remoteReady = true;
          if (wantedTwoWay && localStream) {
            const audioSection = (fixedSdp.split('m=audio')[1] || '').split('m=')[0] || '';
            const acceptsUpload = /a=(sendrecv|recvonly)/.test(audioSection);
            if (!acceptsUpload) { try { localStream.getTracks().forEach((tr) => tr.stop()); localStream = null; } catch (_) {} }
            post({ type: 'twoWay', supported: acceptsUpload });
          }
          while (remoteQueue.length) { try { await pc.addIceCandidate(toIceCand(remoteQueue.shift())); } catch (_) {} }
        } else if (ev.type === 'candidate' && ev.candidate) {
          if (remoteReady) { try { await pc.addIceCandidate(toIceCand(ev.candidate)); } catch (_) {} }
          else remoteQueue.push(ev.candidate);
        } else if (ev.type === 'error') post({ type: 'error', message: String(ev.message || ev.code || 'ha_error') });
      } catch (e) { post({ type: 'error', message: String(e && e.message || e) }); }
    };
    post({ type: 'start' });
    </script>
    </body>
    </html>
    """
}

// MARK: - SwiftUI Camera Surface (WebRTC -> HLS -> Still Frame)

struct CameraSurfaceView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let entityId: String
    let liveRequested: Bool
    let muted: Bool
    var startDelayMs: UInt64 = 0
    var twoWayAudio: Bool = false
    var micMuted: Bool = true
    var onTwoWayStatus: ((Bool) -> Void)? = nil

    @State private var mode: StreamMode = .still
    @State private var stillImage: UIImage?
    @State private var hlsURL: URL?
    @State private var pooledStream: CameraStreamPool.PooledCameraStream?
    @State private var fallbackTask: Task<Void, Never>?
    @State private var viewActive: Bool = true
    @State private var retryNonce = 0

    private enum StreamMode {
        case still
        case webrtc
        case hls
    }

    var body: some View {
        ZStack {
            Color(hex: 0x0B0F17)

            if let stillImage {
                Image(uiImage: stillImage)
                    .resizable()
                    .scaledToFill()
            } else {
                Image(systemName: "video.fill")
                    .font(.system(size: 26))
                    .foregroundStyle(Color.white.opacity(0.25))
            }

            if liveRequested {
                switch mode {
                case .webrtc:
                    if let pooledStream {
                        PooledWebViewHost(
                            webView: pooledStream.webView,
                            muted: muted,
                            twoWayAudio: twoWayAudio,
                            micMuted: micMuted
                        )
                        .opacity(pooledStream.isLive ? 1.0 : 0.01)
                    }
                case .hls:
                    if let hlsURL {
                        HlsPlayerView(url: hlsURL, muted: muted)
                    }
                case .still:
                    EmptyView()
                }
            }

            // Live / Still badge in top-left
            VStack {
                HStack {
                    if liveRequested && (mode == .hls || pooledStream?.isLive == true) {
                        HStack(spacing: 5) {
                            Circle().fill(Color(hex: 0xD93832)).frame(width: 6, height: 6)
                            Text(mode == .webrtc ? "LIVE · WebRTC" : "LIVE · HLS")
                                .font(WcFont.micro)
                                .foregroundStyle(.white)
                        }
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Capsule().fill(Color.black.opacity(0.65)))
                    } else if liveRequested {
                        HStack(spacing: 5) {
                            ProgressView().controlSize(.mini).tint(.white)
                            Text("Connecting…")
                                .font(WcFont.micro)
                                .foregroundStyle(.white)
                        }
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Capsule().fill(Color.black.opacity(0.65)))
                    }
                    Spacer()
                }
                Spacer()
            }
            .padding(8)
        }
        .clipped()
        .task(id: "\(entityId)_\(liveRequested)_\(twoWayAudio)_\(retryNonce)") {
            viewActive = true
            fallbackTask?.cancel()
            fallbackTask = nil
            await loadStill()
            if liveRequested {
                await startBestStream()
            } else {
                detachWebRTC()
                hlsURL = nil
                mode = .still
            }
        }
        .onChange(of: pooledStream?.twoWaySupported) { _, supported in
            if let supported {
                onTwoWayStatus?(supported)
            }
        }
        .onChange(of: pooledStream?.errorMessage) { _, err in
            if err != nil && liveRequested && mode == .webrtc {
                if twoWayAudio {
                    onTwoWayStatus?(false)
                } else {
                    fallbackTask?.cancel()
                    fallbackTask = Task { await fallbackToHlsOrStill() }
                }
            }
        }
        .onDisappear {
            viewActive = false
            fallbackTask?.cancel()
            fallbackTask = nil
            detachWebRTC()
        }
    }

    private func loadStill() async {
        guard let data = try? await app.ha.cameraStill(entityId: entityId) else { return }
        let decoded = await Task.detached(priority: .userInitiated) {
            UIImage(data: data)
        }.value
        if let decoded {
            stillImage = decoded
        }
    }

    private func startBestStream() async {
        let caps = await app.ha.cameraCapabilities(entityId: entityId)
        if caps.contains("web_rtc") || caps.isEmpty {
            detachWebRTC()
            let stream = CameraStreamPool.shared.acquire(
                entityId: entityId,
                ha: app.ha,
                startDelayMs: startDelayMs,
                forceFresh: retryNonce > 0 || twoWayAudio,
                twoWayAudio: twoWayAudio
            )
            pooledStream = stream
            mode = .webrtc
            return
        }
        if twoWayAudio {
            onTwoWayStatus?(false)
        }
        await fallbackToHlsOrStill()
    }

    private func fallbackToHlsOrStill() async {
        detachWebRTC()
        if let raw = await app.ha.cameraStreamURL(entityId: entityId),
           let url = URL(string: raw) {
            hlsURL = url
            mode = .hls
        } else {
            mode = .still
            while !Task.isCancelled && liveRequested && viewActive {
                try? await Task.sleep(nanoseconds: 4_000_000_000)
                if Task.isCancelled || !liveRequested || !viewActive { break }
                await loadStill()
            }
        }
    }

    private func detachWebRTC() {
        if let s = pooledStream {
            CameraStreamPool.shared.release(s)
            pooledStream = nil
        }
    }
}

// MARK: - UIViewRepresentable Hosts

private struct PooledWebViewHost: UIViewRepresentable {
    let webView: WKWebView
    let muted: Bool
    var twoWayAudio: Bool = false
    var micMuted: Bool = true

    func makeUIView(context: Context) -> UIView {
        let container = UIView(frame: .zero)
        container.backgroundColor = UIColor(red: 0x0B / 255.0, green: 0x0F / 255.0, blue: 0x17 / 255.0, alpha: 1.0)
        attach(webView, to: container)
        return container
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        if webView.superview !== uiView {
            attach(webView, to: uiView)
        }
        let micJs = twoWayAudio ? " window.setMicMuted && window.setMicMuted(\(micMuted ? "true" : "false"));" : ""
        webView.evaluateJavaScript("window.setMuted && window.setMuted(\(muted ? "true" : "false"));\(micJs)", completionHandler: nil)
    }

    private func attach(_ wv: WKWebView, to container: UIView) {
        wv.removeFromSuperview()
        wv.translatesAutoresizingMaskIntoConstraints = false
        container.addSubview(wv)
        NSLayoutConstraint.activate([
            wv.leadingAnchor.constraint(equalTo: container.leadingAnchor),
            wv.trailingAnchor.constraint(equalTo: container.trailingAnchor),
            wv.topAnchor.constraint(equalTo: container.topAnchor),
            wv.bottomAnchor.constraint(equalTo: container.bottomAnchor),
        ])
    }
}

private struct HlsPlayerView: UIViewRepresentable {
    let url: URL
    let muted: Bool

    func makeUIView(context: Context) -> PlayerContainerView {
        let view = PlayerContainerView()
        let player = AVPlayer(url: url)
        player.isMuted = muted
        player.play()
        view.playerLayer.player = player
        view.playerLayer.videoGravity = .resizeAspectFill
        return view
    }

    func updateUIView(_ uiView: PlayerContainerView, context: Context) {
        guard let player = uiView.playerLayer.player else { return }
        if (player.currentItem?.asset as? AVURLAsset)?.url != url {
            player.replaceCurrentItem(with: AVPlayerItem(url: url))
            player.play()
        }
        player.isMuted = muted
    }

    static func dismantleUIView(_ uiView: PlayerContainerView, coordinator: ()) {
        uiView.playerLayer.player?.pause()
        uiView.playerLayer.player = nil
    }

    final class PlayerContainerView: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
    }
}

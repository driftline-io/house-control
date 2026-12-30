import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(Network)
import Network
#endif
#if canImport(Security)
import Security
#endif
#if canImport(CryptoKit)
import CryptoKit
#endif

// MARK: - TLS Pin Challenge Evaluator (Cross-Platform)

public enum TlsChallengeDecision: Equatable, Sendable {
    case useSystemTrust
    case acceptPinned
    case rejectPinMismatch
}

public enum TlsPinEvaluator {
    public static func hostPortKey(host: String, port: Int) -> String {
        let trimmed = host.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let effectivePort = port > 0 ? port : 443
        return "\(trimmed):\(effectivePort)"
    }

    public static func decide(
        host: String,
        port: Int,
        presentedLeafSha256Hex: String?,
        pins: [String: EnergyArbiterAndReliability.TlsCertPin]
    ) -> TlsChallengeDecision {
        let key = hostPortKey(host: host, port: port)
        guard pins[key] != nil else {
            return .useSystemTrust
        }
        guard let leafHex = presentedLeafSha256Hex?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              !leafHex.isEmpty else {
            return .rejectPinMismatch
        }
        switch EnergyArbiterAndReliability.verifyTlsPin(hostPort: key, presentedSha256: leafHex, pins: pins) {
        case .matched:
            return .acceptPinned
        case .unpinned:
            return .useSystemTrust
        case .mismatch:
            return .rejectPinMismatch
        }
    }
}

#if canImport(Security) && canImport(CryptoKit)
private func evaluateServerTrustChallenge(
    _ challenge: URLAuthenticationChallenge,
    tlsPinStore: TlsPinStore?,
    completionHandler: @escaping @Sendable (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
) {
    guard challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
          let tlsPinStore else {
        completionHandler(.performDefaultHandling, nil)
        return
    }
    guard let trust = challenge.protectionSpace.serverTrust else {
        completionHandler(.cancelAuthenticationChallenge, nil)
        return
    }
    let leafHex: String?
    let spkiHex: String?
    if let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate],
       let leaf = chain.first {
        let der = SecCertificateCopyData(leaf) as Data
        leafHex = SHA256.hash(data: der).map { String(format: "%02x", $0) }.joined()
        spkiHex = TlsSpkiPinHelper.spkiSha256Hex(for: leaf)
    } else {
        leafHex = nil
        spkiHex = nil
    }
    let eval = TlsSpkiPinHelper.evaluatePinDecision(
        host: challenge.protectionSpace.host,
        port: challenge.protectionSpace.port,
        presentedSpkiHex: spkiHex,
        presentedLeafHex: leafHex,
        pins: tlsPinStore.load()
    )
    if let upgraded = eval.shouldMigrateToSpki {
        let key = TlsPinEvaluator.hostPortKey(host: challenge.protectionSpace.host, port: challenge.protectionSpace.port)
        _ = tlsPinStore.savePin(hostPort: key, sha256Hex: upgraded)
    }
    switch eval.decision {
    case .useSystemTrust:
        completionHandler(.performDefaultHandling, nil)
    case .acceptPinned:
        completionHandler(.useCredential, URLCredential(trust: trust))
    case .rejectPinMismatch:
        completionHandler(.cancelAuthenticationChallenge, nil)
    }
}
#endif

// MARK: - HTTP Transport

public struct HAHTTPRequest: Sendable {
    public var url: URL
    public var method: String
    public var headers: [String: String]
    public var body: Data?
    public var timeout: TimeInterval
    public var followRedirects: Bool

    public init(
        url: URL,
        method: String = "GET",
        headers: [String: String] = [:],
        body: Data? = nil,
        timeout: TimeInterval = 20,
        followRedirects: Bool = false
    ) {
        self.url = url
        self.method = method
        self.headers = headers
        self.body = body
        self.timeout = timeout
        self.followRedirects = followRedirects
    }
}

public struct HAHTTPResponse: Sendable {
    public var statusCode: Int
    public var data: Data
    public var headers: [String: String]

    public var isSuccessful: Bool { (200..<300).contains(statusCode) }
    public var text: String { String(decoding: data, as: UTF8.self) }

    public init(statusCode: Int, data: Data, headers: [String: String] = [:]) {
        self.statusCode = statusCode
        self.data = data
        self.headers = headers
    }
}

public protocol HAHTTPTransport: Sendable {
    func send(_ request: HAHTTPRequest) async throws -> HAHTTPResponse
}

private final class HouseSessionDelegate: NSObject, URLSessionDelegate, URLSessionTaskDelegate, @unchecked Sendable {
    private let allowRedirects: Bool
    private let tlsPinStore: TlsPinStore?

    init(allowRedirects: Bool, tlsPinStore: TlsPinStore?) {
        self.allowRedirects = allowRedirects
        self.tlsPinStore = tlsPinStore
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping @Sendable (URLRequest?) -> Void
    ) {
        completionHandler(allowRedirects ? request : nil)
    }

    #if canImport(Security) && canImport(CryptoKit)
    func urlSession(
        _ session: URLSession,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping @Sendable (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        evaluateServerTrustChallenge(challenge, tlsPinStore: tlsPinStore, completionHandler: completionHandler)
    }
    #endif
}

public final class URLSessionHTTPTransport: HAHTTPTransport, @unchecked Sendable {
    private let redirectSession: URLSession
    private let noRedirectSession: URLSession
    private let redirectDelegate: HouseSessionDelegate
    private let noRedirectDelegate: HouseSessionDelegate

    public init(session: URLSession? = nil, tlsPinStore: TlsPinStore? = nil) {
        let redirDel = HouseSessionDelegate(allowRedirects: true, tlsPinStore: tlsPinStore)
        let noRedirDel = HouseSessionDelegate(allowRedirects: false, tlsPinStore: tlsPinStore)
        self.redirectDelegate = redirDel
        self.noRedirectDelegate = noRedirDel
        if let session {
            self.redirectSession = session
            self.noRedirectSession = session
        } else {
            self.redirectSession = URLSession(configuration: .default, delegate: redirDel, delegateQueue: nil)
            self.noRedirectSession = URLSession(configuration: .default, delegate: noRedirDel, delegateQueue: nil)
        }
    }

    public func send(_ request: HAHTTPRequest) async throws -> HAHTTPResponse {
        var req = URLRequest(url: request.url, timeoutInterval: request.timeout)
        req.httpMethod = request.method
        req.httpBody = request.body
        for (k, v) in request.headers {
            req.setValue(v, forHTTPHeaderField: k)
        }
        let chosenSession = request.followRedirects ? redirectSession : noRedirectSession
        let (data, response) = try await fetchData(for: req, session: chosenSession)
        let http = response as? HTTPURLResponse
        var outHeaders: [String: String] = [:]
        if let all = http?.allHeaderFields {
            for (k, v) in all {
                outHeaders[String(describing: k)] = String(describing: v)
            }
        }
        let code = http?.statusCode ?? 0
        if !request.followRedirects && (300..<400).contains(code) {
            throw URLError(.httpTooManyRedirects)
        }
        return HAHTTPResponse(
            statusCode: code,
            data: data,
            headers: outHeaders
        )
    }

    private func fetchData(for request: URLRequest, session: URLSession) async throws -> (Data, URLResponse) {
        #if canImport(FoundationNetworking)
        return try await withCheckedThrowingContinuation { continuation in
            let task = session.dataTask(with: request) { data, response, error in
                if let error {
                    continuation.resume(throwing: error)
                } else if let response {
                    continuation.resume(returning: (data ?? Data(), response))
                } else {
                    continuation.resume(throwing: URLError(.badServerResponse))
                }
            }
            task.resume()
        }
        #else
        return try await session.data(for: request)
        #endif
    }
}

// MARK: - WebSocket Transport

public protocol HAWebSocketConnection: Sendable {
    func send(text: String) async throws
    func receiveText() async throws -> String
    func ping() async throws
    func close()
}

public protocol HAWebSocketTransport: Sendable {
    func connect(url: URL) async throws -> HAWebSocketConnection
}

#if !os(Linux)
public final class URLSessionWebSocketConnection: HAWebSocketConnection, @unchecked Sendable {
    private let task: URLSessionWebSocketTask

    public init(task: URLSessionWebSocketTask) {
        self.task = task
    }

    public func send(text: String) async throws {
        try await task.send(.string(text))
    }

    public func receiveText() async throws -> String {
        let msg = try await task.receive()
        switch msg {
        case .string(let s):
            return s
        case .data(let d):
            return String(decoding: d, as: UTF8.self)
        @unknown default:
            throw URLError(.cannotDecodeContentData)
        }
    }

    public func ping() async throws {
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            task.sendPing { error in
                if let error {
                    cont.resume(throwing: error)
                } else {
                    cont.resume(returning: ())
                }
            }
        }
    }

    public func close() {
        task.cancel(with: .normalClosure, reason: nil)
    }
}

public final class URLSessionWebSocketTransport: HAWebSocketTransport, @unchecked Sendable {
    private let session: URLSession
    private let delegate: HouseSessionDelegate?

    public init(session: URLSession? = nil, tlsPinStore: TlsPinStore? = nil) {
        if let session {
            self.session = session
            self.delegate = nil
        } else if let tlsPinStore {
            let del = HouseSessionDelegate(allowRedirects: true, tlsPinStore: tlsPinStore)
            self.delegate = del
            self.session = URLSession(configuration: .default, delegate: del, delegateQueue: nil)
        } else {
            self.session = .shared
            self.delegate = nil
        }
    }

    public func connect(url: URL) async throws -> HAWebSocketConnection {
        var req = URLRequest(url: url)
        req.timeoutInterval = 20
        let task = session.webSocketTask(with: req)
        task.resume()
        return URLSessionWebSocketConnection(task: task)
    }
}
#endif

// MARK: - Network Path Monitor (Apple platforms)

#if canImport(Network)
public final class NetworkChangeObserver: @unchecked Sendable {
    private let monitor = NWPathMonitor()
    private let queue = DispatchQueue(label: "com.houseconsole.network-monitor")

    public init() {}

    public func start(onChange: @escaping @Sendable (_ available: Bool) -> Void) {
        monitor.pathUpdateHandler = { path in
            onChange(path.status == .satisfied)
        }
        monitor.start(queue: queue)
    }

    public func stop() {
        monitor.cancel()
    }
}
#endif

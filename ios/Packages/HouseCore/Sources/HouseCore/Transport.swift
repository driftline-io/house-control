import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(Network)
import Network
#endif

// MARK: - HTTP Transport

public struct HAHTTPRequest: Sendable {
    public var url: URL
    public var method: String
    public var headers: [String: String]
    public var body: Data?
    public var timeout: TimeInterval

    public init(
        url: URL,
        method: String = "GET",
        headers: [String: String] = [:],
        body: Data? = nil,
        timeout: TimeInterval = 20
    ) {
        self.url = url
        self.method = method
        self.headers = headers
        self.body = body
        self.timeout = timeout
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

public final class URLSessionHTTPTransport: HAHTTPTransport, @unchecked Sendable {
    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
    }

    public func send(_ request: HAHTTPRequest) async throws -> HAHTTPResponse {
        var req = URLRequest(url: request.url, timeoutInterval: request.timeout)
        req.httpMethod = request.method
        req.httpBody = request.body
        for (k, v) in request.headers {
            req.setValue(v, forHTTPHeaderField: k)
        }
        let (data, response) = try await fetchData(for: req)
        let http = response as? HTTPURLResponse
        var outHeaders: [String: String] = [:]
        if let all = http?.allHeaderFields {
            for (k, v) in all {
                outHeaders[String(describing: k)] = String(describing: v)
            }
        }
        return HAHTTPResponse(
            statusCode: http?.statusCode ?? 0,
            data: data,
            headers: outHeaders
        )
    }

    private func fetchData(for request: URLRequest) async throws -> (Data, URLResponse) {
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

    public init(session: URLSession = .shared) {
        self.session = session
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

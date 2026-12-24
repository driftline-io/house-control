import Foundation
#if canImport(CoreFoundation)
import CoreFoundation
#endif

public typealias JSONObject = [String: JSONValue]

/// Dynamic, strictly `Sendable` JSON value matching Kotlin `kotlinx.serialization.json.JsonElement`.
public enum JSONValue: Equatable, Hashable, Sendable {
    case null
    case bool(Bool)
    case int(Int64)
    case double(Double)
    case string(String)
    case array([JSONValue])
    case object(JSONObject)

    public var isNull: Bool {
        if case .null = self { return true }
        return false
    }

    public var stringValue: String? {
        switch self {
        case .string(let s): return s
        case .bool(let b): return b ? "true" : "false"
        case .int(let i): return String(i)
        case .double(let d):
            if d.isFinite, d.rounded() == d, d >= Double(Int64.min), d <= Double(Int64.max) {
                return String(Int64(d))
            }
            return String(d)
        case .null, .array, .object:
            return nil
        }
    }

    /// Strictly a JSON string primitive (not a bool/number coerced to string).
    public var strictStringValue: String? {
        if case .string(let s) = self { return s }
        return nil
    }

    public var boolValue: Bool? {
        switch self {
        case .bool(let b): return b
        case .string(let s):
            switch s.lowercased() {
            case "true": return true
            case "false": return false
            default: return nil
            }
        default:
            return nil
        }
    }

    public var intValue: Int? {
        switch self {
        case .int(let i): return Int(exactly: i)
        case .double(let d):
            guard d.isFinite, d.rounded() == d, d >= Double(Int.min), d <= Double(Int.max) else { return nil }
            return Int(d)
        case .string(let s): return Int(s)
        default: return nil
        }
    }

    public var int64Value: Int64? {
        switch self {
        case .int(let i): return i
        case .double(let d):
            guard d.isFinite, d.rounded() == d, d >= Double(Int64.min), d <= Double(Int64.max) else { return nil }
            return Int64(d)
        case .string(let s): return Int64(s)
        default: return nil
        }
    }

    public var doubleValue: Double? {
        switch self {
        case .double(let d): return d
        case .int(let i): return Double(i)
        case .string(let s): return Double(s)
        default: return nil
        }
    }

    public var arrayValue: [JSONValue]? {
        if case .array(let a) = self { return a }
        return nil
    }

    public var objectValue: JSONObject? {
        if case .object(let o) = self { return o }
        return nil
    }

    public subscript(key: String) -> JSONValue? {
        if case .object(let o) = self { return o[key] }
        return nil
    }

    public static func parse(_ string: String) throws -> JSONValue {
        guard let data = string.data(using: .utf8) else {
            throw DecodingError.dataCorrupted(.init(codingPath: [], debugDescription: "Invalid UTF-8 string"))
        }
        return try parse(data)
    }

    /// Zero-throw `JSONSerialization`-backed parser (avoids cascading `try? container.decode(...)`
    /// `DecodingError` throws on every WebSocket frame and cache load).
    public static func parse(_ data: Data) throws -> JSONValue {
        let raw = try JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])
        return fromFoundation(raw)
    }

    private static func fromFoundation(_ obj: Any) -> JSONValue {
        if obj is NSNull {
            return .null
        }
        if let s = obj as? String {
            return .string(s)
        }
        if let n = obj as? NSNumber {
            #if canImport(CoreFoundation)
            if CFGetTypeID(n) == CFBooleanGetTypeID() {
                return .bool(n.boolValue)
            }
            #else
            if type(of: n) === type(of: NSNumber(value: true)) {
                return .bool(n.boolValue)
            }
            #endif
            let code = n.objCType.pointee
            // 'Q' (0x51) = unsigned long long; fall back to Double if above Int64.max
            if code == 0x51 && n.uint64Value > UInt64(Int64.max) {
                return .double(n.doubleValue)
            }
            // 'f' (0x66) = float, 'd' (0x64) = double
            if code != 0x66 && code != 0x64 {
                return .int(n.int64Value)
            }
            let d = n.doubleValue
            if let exact = Int64(exactly: d) {
                return .int(exact)
            }
            return .double(d)
        }
        if let arr = obj as? [Any] {
            var out: [JSONValue] = []
            out.reserveCapacity(arr.count)
            for item in arr {
                out.append(fromFoundation(item))
            }
            return .array(out)
        }
        if let dict = obj as? [String: Any] {
            var out: JSONObject = Dictionary(minimumCapacity: dict.count)
            for (k, v) in dict {
                out[k] = fromFoundation(v)
            }
            return .object(out)
        }
        return .null
    }

    public func encodedData(prettyPrinted: Bool = false) throws -> Data {
        let encoder = JSONEncoder()
        if prettyPrinted {
            encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        }
        return try encoder.encode(self)
    }

    public func encodedString(prettyPrinted: Bool = false) throws -> String {
        let data = try encodedData(prettyPrinted: prettyPrinted)
        return String(decoding: data, as: UTF8.self)
    }

    public static func fromEncodable<T: Encodable>(_ value: T) throws -> JSONValue {
        let data = try JSONEncoder().encode(value)
        return try parse(data)
    }

    public func decode<T: Decodable>(_ type: T.Type) throws -> T {
        let data = try encodedData()
        return try JSONDecoder().decode(type, from: data)
    }
}

extension JSONValue: Codable {
    public init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if container.decodeNil() {
            self = .null
        } else if let b = try? container.decode(Bool.self) {
            self = .bool(b)
        } else if let i = try? container.decode(Int64.self) {
            self = .int(i)
        } else if let d = try? container.decode(Double.self) {
            self = .double(d)
        } else if let s = try? container.decode(String.self) {
            self = .string(s)
        } else if let a = try? container.decode([JSONValue].self) {
            self = .array(a)
        } else if let o = try? container.decode(JSONObject.self) {
            self = .object(o)
        } else {
            throw DecodingError.dataCorruptedError(in: container, debugDescription: "Unsupported JSON value")
        }
    }

    public func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        switch self {
        case .null: try container.encodeNil()
        case .bool(let b): try container.encode(b)
        case .int(let i): try container.encode(i)
        case .double(let d): try container.encode(d)
        case .string(let s): try container.encode(s)
        case .array(let a): try container.encode(a)
        case .object(let o): try container.encode(o)
        }
    }
}

extension JSONValue: ExpressibleByNilLiteral {
    public init(nilLiteral: ()) { self = .null }
}
extension JSONValue: ExpressibleByBooleanLiteral {
    public init(booleanLiteral value: Bool) { self = .bool(value) }
}
extension JSONValue: ExpressibleByIntegerLiteral {
    public init(integerLiteral value: Int64) { self = .int(value) }
}
extension JSONValue: ExpressibleByFloatLiteral {
    public init(floatLiteral value: Double) { self = .double(value) }
}
extension JSONValue: ExpressibleByStringLiteral {
    public init(stringLiteral value: String) { self = .string(value) }
}
extension JSONValue: ExpressibleByArrayLiteral {
    public init(arrayLiteral elements: JSONValue...) { self = .array(elements) }
}
extension JSONValue: ExpressibleByDictionaryLiteral {
    public init(dictionaryLiteral elements: (String, JSONValue)...) {
        self = .object(Dictionary(uniqueKeysWithValues: elements))
    }
}

public extension Dictionary where Key == String, Value == JSONValue {
    func str(_ key: String) -> String? {
        self[key]?.stringValue
    }

    func strictStr(_ key: String) -> String? {
        self[key]?.strictStringValue
    }

    func int(_ key: String) -> Int? {
        self[key]?.intValue
    }

    func int64(_ key: String) -> Int64? {
        self[key]?.int64Value
    }

    func double(_ key: String) -> Double? {
        self[key]?.doubleValue
    }

    func bool(_ key: String) -> Bool? {
        self[key]?.boolValue
    }

    func obj(_ key: String) -> JSONObject? {
        self[key]?.objectValue
    }

    func arr(_ key: String) -> [JSONValue]? {
        self[key]?.arrayValue
    }

    func strings(_ key: String) -> [String] {
        self[key]?.arrayValue?.compactMap(\.stringValue) ?? []
    }
}

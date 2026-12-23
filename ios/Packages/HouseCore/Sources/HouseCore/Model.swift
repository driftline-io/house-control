import Foundation

/// One Home Assistant entity as kept in memory by the console.
public struct Entity: Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var state: String
    public var attrs: JSONObject
    public var lastChanged: Double

    public init(id: String, state: String, attrs: JSONObject = [:], lastChanged: Double = 0.0) {
        self.id = id
        self.state = state
        self.attrs = attrs
        self.lastChanged = lastChanged
    }

    public var domain: String {
        if let dot = id.firstIndex(of: ".") {
            return String(id[..<dot])
        }
        return id
    }

    public var slug: String {
        if let dot = id.firstIndex(of: ".") {
            return String(id[id.index(after: dot)...])
        }
        return id
    }

    public var name: String {
        attrs.str("friendly_name")?.nilIfBlank ?? slug.replacingOccurrences(of: "_", with: " ")
    }

    public var isOn: Bool { state == "on" }
    public var available: Bool { state != "unavailable" && state != "unknown" }

    public func int(_ key: String) -> Int? { attrs.int(key) }
    public func double(_ key: String) -> Double? { attrs.double(key) }
    public func str(_ key: String) -> String? { attrs.str(key) }
    public func strings(_ key: String) -> [String] { attrs.strings(key) }
}

public struct Area: Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var floor: String?
    public var icon: String?
    public var floorLevel: Int

    public init(id: String, name: String, floor: String?, icon: String? = nil, floorLevel: Int = 0) {
        self.id = id
        self.name = name
        self.floor = floor
        self.icon = icon
        self.floorLevel = floorLevel
    }
}

public struct HaDevice: Equatable, Hashable, Sendable {
    public var name: String
    public var model: String?
    public var manufacturer: String?

    public init(name: String, model: String? = nil, manufacturer: String? = nil) {
        self.name = name
        self.model = model
        self.manufacturer = manufacturer
    }
}

public struct HaUser: Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var isAdmin: Bool
    public var isOwner: Bool

    public init(id: String, name: String, isAdmin: Bool, isOwner: Bool) {
        self.id = id
        self.name = name
        self.isAdmin = isAdmin
        self.isOwner = isOwner
    }
}

public struct IntercomEvent: Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var sender: String
    public var senderId: String
    public var target: String
    public var message: String
    public var mediaContentId: String?
    public var timestamp: Int64

    public init(
        id: String,
        sender: String,
        senderId: String,
        target: String,
        message: String,
        mediaContentId: String?,
        timestamp: Int64
    ) {
        self.id = id
        self.sender = sender
        self.senderId = senderId
        self.target = target
        self.message = message
        self.mediaContentId = mediaContentId
        self.timestamp = timestamp
    }
}

public struct ServiceCallEvent: Equatable, Sendable {
    public var domain: String
    public var service: String
    public var entityIds: [String]
    public var data: JSONObject
    public var ts: Int64

    public init(domain: String, service: String, entityIds: [String], data: JSONObject, ts: Int64) {
        self.domain = domain
        self.service = service
        self.entityIds = entityIds
        self.data = data
        self.ts = ts
    }
}

public struct ServiceCallSpec: Equatable, Sendable {
    public var domain: String
    public var service: String
    public var entityId: String
    public var data: JSONObject

    public init(domain: String, service: String, entityId: String, data: JSONObject = [:]) {
        self.domain = domain
        self.service = service
        self.entityId = entityId
        self.data = data
    }
}

public struct LogbookEntry: Equatable, Sendable {
    public var whenMs: Int64
    public var name: String
    public var message: String
    public var entityId: String?
    public var state: String?
    public var domain: String?
    public var contextName: String?
    public var contextEntityId: String?

    public init(
        whenMs: Int64,
        name: String,
        message: String,
        entityId: String?,
        state: String? = nil,
        domain: String? = nil,
        contextName: String? = nil,
        contextEntityId: String? = nil
    ) {
        self.whenMs = whenMs
        self.name = name
        self.message = message
        self.entityId = entityId
        self.state = state
        self.domain = domain
        self.contextName = contextName
        self.contextEntityId = contextEntityId
    }
}

public struct HaNotification: Equatable, Identifiable, Sendable {
    public var id: String
    public var title: String
    public var message: String
    public var createdAt: String?

    public init(id: String, title: String, message: String, createdAt: String?) {
        self.id = id
        self.title = title
        self.message = message
        self.createdAt = createdAt
    }
}

public struct MediaBrowseItem: Equatable, Sendable {
    public var title: String
    public var mediaClass: String
    public var mediaContentType: String
    public var mediaContentId: String
    public var canPlay: Bool
    public var canExpand: Bool
    public var thumbnail: String?
    public var children: [MediaBrowseItem]

    public init(
        title: String,
        mediaClass: String,
        mediaContentType: String,
        mediaContentId: String,
        canPlay: Bool,
        canExpand: Bool,
        thumbnail: String?,
        children: [MediaBrowseItem]
    ) {
        self.title = title
        self.mediaClass = mediaClass
        self.mediaContentType = mediaContentType
        self.mediaContentId = mediaContentId
        self.canPlay = canPlay
        self.canExpand = canExpand
        self.thumbnail = thumbnail
        self.children = children
    }
}

public struct AssistResult: Equatable, Sendable {
    public var speech: String
    public var success: Bool

    public init(speech: String, success: Bool) {
        self.speech = speech
        self.success = success
    }
}

/// Home Assistant's compact entity stream (`subscribe_entities`):
/// `"a"` adds whole entities, `"c"` changes (`"+"` set, `"-"` removed attributes), `"r"` removes.
public enum Compressed {
    public static func apply(current: [String: Entity], event: JSONObject) -> [String: Entity] {
        var out = current
        if let adds = event.obj("a") {
            for (id, value) in adds {
                guard let o = value.objectValue else { continue }
                let state = o.str("s") ?? "unknown"
                let attrs = o.obj("a") ?? [:]
                let lc = o.double("lc") ?? o.double("lu") ?? 0.0
                out[id] = Entity(id: id, state: state, attrs: attrs, lastChanged: lc)
            }
        }
        if let changes = event.obj("c") {
            for (id, value) in changes {
                guard var entity = out[id], let o = value.objectValue else { continue }
                if let plus = o.obj("+") {
                    var attrs = entity.attrs
                    if let addedAttrs = plus.obj("a") {
                        for (k, v) in addedAttrs {
                            attrs[k] = v
                        }
                    }
                    let newState = plus.str("s") ?? entity.state
                    let newLc: Double
                    if let lc = plus.double("lc") {
                        newLc = lc
                    } else if plus["s"] != nil {
                        newLc = plus.double("lu") ?? entity.lastChanged
                    } else {
                        newLc = entity.lastChanged
                    }
                    entity = Entity(id: id, state: newState, attrs: attrs, lastChanged: newLc)
                }
                if let minus = o.obj("-"), let gone = minus.arr("a") {
                    let keysToRemove = gone.compactMap(\.stringValue)
                    if !keysToRemove.isEmpty {
                        var attrs = entity.attrs
                        for k in keysToRemove {
                            attrs.removeValue(forKey: k)
                        }
                        entity = Entity(id: id, state: entity.state, attrs: attrs, lastChanged: entity.lastChanged)
                    }
                }
                out[id] = entity
            }
        }
        if let removes = event.arr("r") {
            for item in removes {
                if let id = item.stringValue {
                    out.removeValue(forKey: id)
                }
            }
        }
        return out
    }
}

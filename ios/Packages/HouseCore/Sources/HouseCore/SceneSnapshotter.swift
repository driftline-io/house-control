import Foundation

/// Pure, unit-testable snapshot & restore logic for Saved Moods/Scenes and 6-second Undo.
public enum SceneSnapshotter {
    public static let supportedDomains: Set<String> = ["light", "cover", "switch", "fan", "input_boolean", "climate"]
    public static let moodDomains: Set<String> = ["light", "cover", "switch", "fan"]
    private static let rgbColorModes: Set<String> = ["rgb", "rgbw", "rgbww", "hs", "xy"]
    private static let ignoredEffects: Set<String> = ["none", "solid", "off", ""]

    public static let defaultDoorbellReplies: [String] = EntityResolver.defaultDoorbellReplies

    public static func capture(_ entity: Entity) -> CapturedEntityState? {
        guard entity.available, supportedDomains.contains(entity.domain) else { return nil }
        switch entity.domain {
        case "light":
            if !entity.isOn {
                return CapturedEntityState(entityId: entity.id, domain: "light", state: "off")
            }
            let colorMode = entity.str("color_mode")?.lowercased()
            let brightness = entity.int("brightness").map { min(max($0, 1), 255) }
            let kelvin: Int?
            if let k = entity.int("color_temp_kelvin") {
                kelvin = k
            } else if let mired = entity.double("color_temp"), mired > 0.0 {
                kelvin = Int((1_000_000.0 / mired).rounded())
            } else {
                kelvin = nil
            }
            let rgb: [Int]?
            if let arr = entity.attrs["rgb_color"]?.arrayValue {
                let ints = arr.compactMap(\.intValue)
                rgb = ints.count == 3 ? ints : nil
            } else {
                rgb = nil
            }
            let rawEffect = entity.str("effect")?.trimmingCharacters(in: .whitespacesAndNewlines)
            let effect = rawEffect.flatMap { ignoredEffects.contains($0.lowercased()) ? nil : $0 }
            return CapturedEntityState(
                entityId: entity.id,
                domain: "light",
                state: "on",
                brightness: brightness,
                colorMode: colorMode,
                colorTempKelvin: kelvin,
                rgbColor: rgb,
                effect: effect
            )
        case "cover":
            let pos = entity.int("current_position").map { min(max($0, 0), 100) }
            return CapturedEntityState(
                entityId: entity.id,
                domain: "cover",
                state: entity.state,
                coverPosition: pos
            )
        case "switch", "fan", "input_boolean":
            return CapturedEntityState(
                entityId: entity.id,
                domain: entity.domain,
                state: entity.isOn ? "on" : "off"
            )
        case "climate":
            return CapturedEntityState(
                entityId: entity.id,
                domain: "climate",
                state: entity.state,
                targetTemp: entity.double("temperature")
            )
        default:
            return nil
        }
    }

    public static func captureAll(_ entities: [Entity]) -> [CapturedEntityState] {
        entities.compactMap(capture)
    }

    /// Converts captured states back into HA service calls.
    /// Enforces HA's light schema rule: never send both `rgb_color` and `color_temp_kelvin`.
    public static func buildRestoreCalls(_ states: [CapturedEntityState]) -> [ServiceCallSpec] {
        var out: [ServiceCallSpec] = []
        for s in states {
            switch s.domain {
            case "light":
                if s.state == "off" {
                    out.append(ServiceCallSpec(domain: "light", service: "turn_off", entityId: s.entityId))
                } else {
                    var payload: JSONObject = [:]
                    if let b = s.brightness {
                        payload["brightness"] = .int(Int64(min(max(b, 1), 255)))
                    }
                    let modeIsRgb = s.colorMode.map { rgbColorModes.contains($0) } ?? false
                    let preferRgb = s.rgbColor != nil && (modeIsRgb || s.colorTempKelvin == nil)
                    let preferKelvin = s.colorTempKelvin != nil && !preferRgb && (s.colorMode == "color_temp" || s.colorMode == nil)
                    if preferRgb, let rgb = s.rgbColor {
                        payload["rgb_color"] = .array(rgb.map { .int(Int64(min(max($0, 0), 255))) })
                    } else if preferKelvin, let k = s.colorTempKelvin {
                        payload["color_temp_kelvin"] = .int(Int64(min(max(k, 1500), 9000)))
                    }
                    if let eff = s.effect, !eff.isBlank {
                        payload["effect"] = .string(eff)
                    }
                    out.append(ServiceCallSpec(domain: "light", service: "turn_on", entityId: s.entityId, data: payload))
                }
            case "cover":
                if let pos = s.coverPosition {
                    out.append(ServiceCallSpec(
                        domain: "cover",
                        service: "set_cover_position",
                        entityId: s.entityId,
                        data: ["position": .int(Int64(min(max(pos, 0), 100)))]
                    ))
                } else {
                    let svc = (s.state == "closed" || s.state == "closing") ? "close_cover" : "open_cover"
                    out.append(ServiceCallSpec(domain: "cover", service: svc, entityId: s.entityId))
                }
            case "switch", "fan", "input_boolean":
                let svc = s.state == "on" ? "turn_on" : "turn_off"
                out.append(ServiceCallSpec(domain: s.domain, service: svc, entityId: s.entityId))
            case "climate":
                out.append(ServiceCallSpec(
                    domain: "climate",
                    service: "set_hvac_mode",
                    entityId: s.entityId,
                    data: ["hvac_mode": .string(s.state)]
                ))
                if s.state != "off", let temp = s.targetTemp {
                    out.append(ServiceCallSpec(
                        domain: "climate",
                        service: "set_temperature",
                        entityId: s.entityId,
                        data: ["temperature": .double(temp)]
                    ))
                }
            default:
                break
            }
        }
        return out
    }

    public static func describeState(_ s: CapturedEntityState) -> String {
        switch s.domain {
        case "light":
            if s.state == "off" { return "Off" }
            var parts: [String] = []
            if let b = s.brightness {
                parts.append("\(Int(((Double(b) / 255.0) * 100.0).rounded()))%")
            }
            let modeIsRgb = s.colorMode.map { rgbColorModes.contains($0) } ?? false
            if modeIsRgb && s.rgbColor != nil {
                parts.append("Color")
            } else if let k = s.colorTempKelvin {
                parts.append("\(k)K")
            }
            if let eff = s.effect {
                parts.append(eff)
            }
            return parts.isEmpty ? "On" : parts.joined(separator: " · ")
        case "cover":
            if let pos = s.coverPosition { return "\(pos)%" }
            return s.state.capitalizingFirstLetter()
        case "climate":
            if s.state == "off" { return "Off" }
            var parts = [s.state.replacingOccurrences(of: "_", with: " ").capitalizingFirstLetter()]
            if let temp = s.targetTemp {
                parts.append("\(Int(temp.rounded()))°")
            }
            return parts.joined(separator: " · ")
        default:
            return s.state == "on" ? "On" : "Off"
        }
    }

    public static func makeSceneId(name: String, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> String {
        let rawSlug = name.lowercased()
            .replacingRegex("[^a-z0-9]+", with: "_")
            .trimmingCharacters(in: CharacterSet(charactersIn: "_"))
        let slug = rawSlug.isEmpty ? "mood" : String(rawSlug.prefix(28))
        return "mood_\(slug)_\(nowMs % 100_000)"
    }
}

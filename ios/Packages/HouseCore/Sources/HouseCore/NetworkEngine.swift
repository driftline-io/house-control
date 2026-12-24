import Foundation

// MARK: - Network Hardware, Topology & Client Discovery (Parity with Android `Network.kt`)

public enum NetworkNodeKind: String, Equatable, Sendable {
    case gateway
    case `switch`
    case accessPoint

    public var label: String {
        switch self {
        case .gateway: return "Gateway"
        case .switch: return "Switch"
        case .accessPoint: return "Access Point"
        }
    }

    public var sortOrder: Int {
        switch self {
        case .gateway: return 0
        case .switch: return 1
        case .accessPoint: return 2
        }
    }
}

public enum RadioBand: String, CaseIterable, Equatable, Sendable {
    case wifi6 = "Wi-Fi 6 / 6 GHz"
    case wifi5 = "Wi-Fi 5 GHz"
    case wifi24 = "Wi-Fi 2.4 GHz"
    case wired = "Wired LAN"
}

public struct NetworkNode: Equatable, Identifiable, Sendable {
    public var id: String { slug }
    public let slug: String
    public let name: String
    public let kind: NetworkNodeKind
    public let stateText: String
    public let online: Bool
    public let mac: String?
    public let ip: String?
    public let cpuPct: Double?
    public let memPct: Double?
    public let uptimeIso: String?
    public let uplinkMac: String?
    public var parentSlug: String?
    public var clientCount: Int?
    public var trackedClientCount: Int
    public let temperatures: [(label: String, celsius: Double)]
    public let ledLight: Entity?
    public let restartButton: Entity?
    public let updateEntity: Entity?
    public var maxLinkSpeedMbps: Int?
    public var rxMbps: Double?
    public var txMbps: Double?

    public static func == (lhs: NetworkNode, rhs: NetworkNode) -> Bool {
        lhs.slug == rhs.slug
            && lhs.stateText == rhs.stateText
            && lhs.online == rhs.online
            && lhs.cpuPct == rhs.cpuPct
            && lhs.memPct == rhs.memPct
            && lhs.clientCount == rhs.clientCount
            && lhs.trackedClientCount == rhs.trackedClientCount
            && lhs.rxMbps == rhs.rxMbps
            && lhs.txMbps == rhs.txMbps
    }
}

public struct WifiSsid: Equatable, Identifiable, Sendable {
    public var id: String { slug }
    public let slug: String
    public let name: String
    public let clients: Int?
    public let enabledSwitch: Entity?
    public let qrImageEntity: Entity?
}

public struct PoePortControl: Equatable, Identifiable, Sendable {
    public let id: String
    public let label: String
    public let deviceName: String
    public let powerWatts: Double?
    public let powerCycleButton: Entity?
    public let poeSwitch: Entity?
}

public struct NetworkClient: Equatable, Identifiable, Sendable {
    public var id: String { entityId }
    public let entityId: String
    public let name: String
    public let online: Bool
    public let ip: String?
    public let mac: String?
    public let hostName: String?
    public let vendor: String?
    public let apSlug: String?
    public let apName: String?
    public let essid: String?
    public let radioBand: RadioBand
    public let radioProto: String?
    public let isGuest: Bool
    public let rxMbps: Double?
    public let txMbps: Double?
    public let linkSpeedMbps: Int?

    public var totalLiveMbps: Double {
        (rxMbps ?? 0.0) + (txMbps ?? 0.0)
    }
}

public struct WanMetric: Equatable, Identifiable, Sendable {
    public var id: String { label }
    public let label: String
    public let value: String
    public let unit: String
    public let healthy: Bool?

    public init(label: String, value: String, unit: String, healthy: Bool? = nil) {
        self.label = label
        self.value = value
        self.unit = unit
        self.healthy = healthy
    }
}

public struct ThroughputSummary: Equatable, Sendable {
    public let downloadMbps: Double?
    public let uploadMbps: Double?
    public let isLiveRate: Bool
    public let speedtestDownMbps: Double?
    public let speedtestUpMbps: Double?
    public let totalRxGb: Double?
    public let totalTxGb: Double?
    public let sourceLabel: String

    public init(
        downloadMbps: Double? = nil,
        uploadMbps: Double? = nil,
        isLiveRate: Bool = false,
        speedtestDownMbps: Double? = nil,
        speedtestUpMbps: Double? = nil,
        totalRxGb: Double? = nil,
        totalTxGb: Double? = nil,
        sourceLabel: String = ""
    ) {
        self.downloadMbps = downloadMbps
        self.uploadMbps = uploadMbps
        self.isLiveRate = isLiveRate
        self.speedtestDownMbps = speedtestDownMbps
        self.speedtestUpMbps = speedtestUpMbps
        self.totalRxGb = totalRxGb
        self.totalTxGb = totalTxGb
        self.sourceLabel = sourceLabel
    }
}

public struct NetworkSnapshot: Equatable, Sendable {
    public let nodes: [NetworkNode]
    public let ssids: [WifiSsid]
    public let poePorts: [PoePortControl]
    public let firewallRules: [Entity]
    public let clients: [NetworkClient]
    public let wanMetrics: [WanMetric]
    public let internetOk: Bool?
    public let throughput: ThroughputSummary

    public var hasAnything: Bool {
        !nodes.isEmpty || !ssids.isEmpty || !clients.isEmpty || !wanMetrics.isEmpty || !poePorts.isEmpty || !firewallRules.isEmpty
    }
    public var onlineClients: Int { clients.filter(\.online).count }
    public var onlineNodes: Int { nodes.filter(\.online).count }

    public var bandCounts: [(RadioBand, Int)] {
        let on = clients.filter(\.online)
        return RadioBand.allCases.compactMap { b in
            let cnt = on.filter { $0.radioBand == b }.count
            return cnt > 0 ? (b, cnt) : nil
        }
    }

    public var topTalkers: [NetworkClient] {
        clients.filter { $0.online && $0.totalLiveMbps >= 0.01 }
            .sorted { $0.totalLiveMbps > $1.totalLiveMbps }
    }
}

public enum NetworkDiscovery {
    private static let gatewayTokens = ["udm", "ugw", "uxg", "ucg", "usg", "dream", "gateway", "router", "opnsense", "pfsense", "edgerouter"]
    private static let switchTokens = ["usw", "switch", "_poe", "poe_", "flex_mini", "aggregation", "pro_max"]
    private static let nodeStateValues: Set<String> = ["connected", "disconnected", "adopting", "upgrading", "provisioning", "isolated", "online", "offline"]
    private static let onlineNodeStates: Set<String> = ["connected", "online", "upgrading", "provisioning"]
    private static let excludedTokens = [
        "wind", "tesla", "ev_", "_ev", "solar", "battery", "backup", "free_memory",
        "disk_", "storage", "printer", "washing_machine", "spin_speed", "fan_speed",
        "mobile_rx", "mobile_tx", "app_rx", "app_tx", "total_rx_gb", "total_tx_gb",
    ]
    private static let wanThroughputTokens = [
        "wan", "internet", "gateway", "udm", "ucg", "uxg", "usg", "unifi", "router",
        "modem", "opnsense", "pfsense", "upnp", "igd", "throughput", "bandwidth",
        "download_rate", "upload_rate", "b_received", "b_sent", "kib_s", "mib_s",
    ]
    private static let downTokens: Set<String> = ["download", "down", "rx", "receive", "received", "inbound", "ingress", "in"]
    private static let upTokens: Set<String> = ["upload", "up", "tx", "transmit", "transmitted", "sent", "outbound", "egress", "out"]
    private static let clientRxSuffixes = ["_rx_rate", "_download_rate", "_rx_throughput", "_rx_bytes", "_rx"]
    private static let clientTxSuffixes = ["_tx_rate", "_upload_rate", "_tx_throughput", "_tx_bytes", "_tx"]

    public static func discover(entities: [String: Entity]) -> NetworkSnapshot {
        var primarySlugs: [String] = []
        var slugSet: Set<String> = []
        func addSlug(_ s: String) {
            if !s.isEmpty && slugSet.insert(s).inserted { primarySlugs.append(s) }
        }

        for e in entities.values {
            let slug = e.slug.lowercased()
            if e.domain == "sensor" && slug.hasSuffix("_cpu_utilization") {
                addSlug(String(slug.dropLast("_cpu_utilization".count)))
            } else if e.domain == "sensor" && slug.hasSuffix("_memory_utilization") {
                addSlug(String(slug.dropLast("_memory_utilization".count)))
            } else if e.domain == "sensor" && slug.hasSuffix("_uptime") && e.str("device_class") == "timestamp" {
                addSlug(String(slug.dropLast("_uptime".count)))
            } else if e.domain == "sensor" && slug.hasSuffix("_state") && nodeStateValues.contains(e.state.lowercased()) {
                addSlug(String(slug.dropLast("_state".count)))
            }
        }
        for e in entities.values where e.domain == "sensor" && e.slug.lowercased().hasSuffix("_uplink_mac") {
            let base = String(e.slug.lowercased().dropLast("_uplink_mac".count))
            if entities["sensor.\(base)_state"] != nil || entities["sensor.\(base)_uptime"] != nil || entities["button.\(base)_restart"] != nil {
                addSlug(base)
            }
        }

        let rawNodes = primarySlugs
            .compactMap { buildNode(slug: $0, entities: entities) }
            .sorted {
                if $0.kind.sortOrder != $1.kind.sortOrder { return $0.kind.sortOrder < $1.kind.sortOrder }
                return $0.name.lowercased() < $1.name.lowercased()
            }

        let nodeSlugs = Set(rawNodes.map(\.slug))
        var nodeByMac: [String: NetworkNode] = [:]
        for n in rawNodes {
            if let mac = n.mac?.lowercased() { nodeByMac[mac] = n }
        }
        let hwTrackerIds = Set(rawNodes.map { "device_tracker.\($0.slug)" })
        let hwMacs = Set(nodeByMac.keys)

        let primaryGateway = rawNodes.first(where: { $0.kind == .gateway })
        let primarySwitch = rawNodes.first(where: { $0.kind == .switch })
        let linkedNodes: [NetworkNode] = rawNodes.map { n in
            var copy = n
            if let upMac = n.uplinkMac?.lowercased(), let parent = nodeByMac[upMac], parent.slug != n.slug {
                copy.parentSlug = parent.slug
            } else {
                switch n.kind {
                case .gateway: copy.parentSlug = nil
                case .switch: copy.parentSlug = primaryGateway?.slug
                case .accessPoint: copy.parentSlug = primarySwitch?.slug ?? primaryGateway?.slug
                }
            }
            return copy
        }

        // Wi-Fi SSIDs
        var ssidBases: [String] = []
        var ssidSeen: Set<String> = []
        for e in entities.values where e.available {
            let obj = e.slug.lowercased()
            if e.domain == "sensor" && obj.hasSuffix("_clients") {
                let base = String(obj.dropLast("_clients".count))
                if !nodeSlugs.contains(base) && !isLikelyHardwareSlug(base) && ssidSeen.insert(base).inserted {
                    ssidBases.append(base)
                }
            } else if e.domain == "image" && obj.hasSuffix("_qr_code") {
                let base = stripTrailingDigitsSuffix(String(obj.dropLast("_qr_code".count)))
                if !nodeSlugs.contains(base) && ssidSeen.insert(base).inserted {
                    ssidBases.append(base)
                }
            }
        }
        let ssids: [WifiSsid] = ssidBases.compactMap { base in
            let cEnt = entities["sensor.\(base)_clients"]?.available == true ? entities["sensor.\(base)_clients"] : nil
            let sEnt = entities["switch.\(base)_enabled"]?.available == true ? entities["switch.\(base)_enabled"] : (entities["switch.\(base)"]?.available == true ? entities["switch.\(base)"] : nil)
            let qrEnt = entities.values.first(where: { $0.domain == "image" && $0.available && $0.slug.lowercased().hasPrefix("\(base)_qr_code") })
            if cEnt == nil && sEnt == nil && qrEnt == nil { return nil }
            let rawName = (cEnt?.name ?? sEnt?.name ?? qrEnt?.name ?? base)
                .replacingOccurrences(of: " Clients", with: "", options: .caseInsensitive)
                .replacingOccurrences(of: " Enabled", with: "", options: .caseInsensitive)
                .replacingOccurrences(of: " QR code", with: "", options: .caseInsensitive)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            return WifiSsid(
                slug: base,
                name: rawName.isEmpty ? prettifySlug(base) : rawName,
                clients: cEnt.flatMap { Double($0.state) }.map { Int($0.rounded()) },
                enabledSwitch: sEnt,
                qrImageEntity: qrEnt
            )
        }.sorted { ($0.clients ?? -1) > ($1.clients ?? -1) }

        // PoE Ports
        let poePowers = Dictionary(entities.values.filter { $0.domain == "sensor" && $0.available && $0.slug.lowercased().hasSuffix("_poe_power") }
            .map { (String($0.slug.lowercased().dropLast("_poe_power".count)), $0) }, uniquingKeysWith: { a, _ in a })
        let poeSwitches = Dictionary(entities.values.filter { $0.domain == "switch" && $0.available && $0.slug.lowercased().hasSuffix("_poe") }
            .map { (String($0.slug.lowercased().dropLast("_poe".count)), $0) }, uniquingKeysWith: { a, _ in a })
        let poeCycles = Dictionary(entities.values.filter { $0.domain == "button" && $0.state != "unavailable" && $0.slug.lowercased().hasSuffix("_power_cycle") }
            .map { (String($0.slug.lowercased().dropLast("_power_cycle".count)), $0) }, uniquingKeysWith: { a, _ in a })
        let poeKeys = Array(Set(poePowers.keys).union(poeSwitches.keys).union(poeCycles.keys)).sorted()
        let poePorts: [PoePortControl] = poeKeys.map { key in
            let btn = poeCycles[key]
            let pwr = poePowers[key]
            let sw = poeSwitches[key]
            let owner = linkedNodes.first(where: { key.hasPrefix("\($0.slug)_") })
            let short = (btn?.name ?? pwr?.name ?? sw?.name ?? prettifySlug(key))
                .replacingOccurrences(of: " Power cycle", with: "", options: .caseInsensitive)
                .replacingOccurrences(of: " PoE power", with: "", options: .caseInsensitive)
                .replacingOccurrences(of: " PoE", with: "", options: .caseInsensitive)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            return PoePortControl(
                id: key,
                label: short.isEmpty ? prettifySlug(key) : short,
                deviceName: owner?.name ?? prettifySlug(key),
                powerWatts: pwr.flatMap { Double($0.state) },
                powerCycleButton: btn,
                poeSwitch: sw
            )
        }

        // Firewall Switches
        var seenRuleNames: Set<String> = []
        let firewallRules = entities.values
            .filter { e in
                let low = e.id.lowercased()
                return e.domain == "switch" && e.available && (
                    low.contains("unifi_network_") || low.contains("firewall") || low.contains("port_forward") || low.contains("reverse_proxy")
                )
            }
            .sorted { $0.id < $1.id }
            .filter { seenRuleNames.insert($0.name.lowercased()).inserted }

        // WAN Metrics & Client Traffic
        var wanMetrics: [WanMetric] = []
        var stDown: Double?
        var stUp: Double?
        var bestDown: (mbps: Double, score: Int, label: String)?
        var bestUp: (mbps: Double, score: Int, label: String)?
        var clientRxRate: [String: Double] = [:]
        var clientTxRate: [String: Double] = [:]
        var linkSpeedBySlug: [String: Int] = [:]
        let gwSlugs = Set(linkedNodes.filter { $0.kind == .gateway }.map(\.slug))

        for e in entities.values.sorted(by: { $0.id < $1.id }) where e.domain == "sensor" && e.available {
            let low = e.id.lowercased()
            let obj = e.slug.lowercased()
            let nameLow = e.name.lowercased()
            guard let num = Double(e.state), num.isFinite else { continue }
            let unit = e.str("unit_of_measurement") ?? ""
            let dc = (e.str("device_class") ?? "").lowercased()
            if excludedTokens.contains(where: { obj.contains($0) || nameLow.contains($0) }) { continue }

            if low.contains("wan") && low.contains("latency") {
                wanMetrics.append(WanMetric(label: "Latency", value: "\(Int(num.rounded()))", unit: unit.isEmpty ? "ms" : unit, healthy: num < 100.0))
            } else if low.contains("speedtest") || low.contains("speed_test") {
                let mbps = normalizeRateToMbps(num, unit: unit) ?? num
                if low.contains("down") {
                    if stDown == nil { stDown = mbps }
                    let f = formatThroughput(mbps)
                    wanMetrics.append(WanMetric(label: "Download", value: f.value, unit: f.unit))
                } else if low.contains("up") {
                    if stUp == nil { stUp = mbps }
                    let f = formatThroughput(mbps)
                    wanMetrics.append(WanMetric(label: "Upload", value: f.value, unit: f.unit))
                } else if low.contains("ping") {
                    wanMetrics.append(WanMetric(label: "Ping", value: "\(Int(num.rounded()))", unit: unit.isEmpty ? "ms" : unit, healthy: num < 100.0))
                }
            } else if obj.hasSuffix("_link_speed") || obj.contains("_link_speed_") {
                if let mbps = normalizeRateToMbps(num, unit: unit.isEmpty ? "Mbit/s" : unit).map({ Int($0.rounded()) }), mbps > 0 {
                    let base = obj.replacingOccurrences(of: "_wi_fi_link_speed", with: "").replacingOccurrences(of: "_link_speed", with: "")
                    linkSpeedBySlug[base] = max(linkSpeedBySlug[base] ?? 0, mbps)
                }
            } else if let rateMbps = (dc == "data_rate" || normalizeRateToMbps(1.0, unit: unit) != nil) ? normalizeRateToMbps(num, unit: unit) : nil {
                if isWanThroughput(obj: obj, nameLow: nameLow, gatewaySlugs: gwSlugs) {
                    let dir = classifyDirection(obj: obj, nameLow: nameLow)
                    let score = scoreWan(obj: obj, nameLow: nameLow, gatewaySlugs: gwSlugs)
                    if dir == 1, bestDown == nil || score > bestDown!.score {
                        bestDown = (rateMbps, score, obj.contains("wan") ? "WAN Live" : "Gateway Live")
                    } else if dir == 2, bestUp == nil || score > bestUp!.score {
                        bestUp = (rateMbps, score, obj.contains("wan") ? "WAN Live" : "Gateway Live")
                    }
                } else if let rxBase = extractClientBase(obj: obj, suffixes: clientRxSuffixes), !nodeSlugs.contains(rxBase) {
                    clientRxRate[rxBase] = rateMbps
                } else if let txBase = extractClientBase(obj: obj, suffixes: clientTxSuffixes), !nodeSlugs.contains(txBase) {
                    clientTxRate[txBase] = rateMbps
                }
            }
        }

        if let bestDown, !wanMetrics.contains(where: { $0.label.caseInsensitiveCompare("Download") == .orderedSame }) {
            let f = formatThroughput(bestDown.mbps)
            wanMetrics.insert(WanMetric(label: "Download", value: f.value, unit: f.unit), at: 0)
        }
        if let bestUp, !wanMetrics.contains(where: { $0.label.caseInsensitiveCompare("Upload") == .orderedSame }) {
            let f = formatThroughput(bestUp.mbps)
            wanMetrics.insert(WanMetric(label: "Upload", value: f.value, unit: f.unit), at: min(1, wanMetrics.count))
        }

        let internetChecks = entities.values.filter {
            $0.domain == "binary_sensor" && $0.available && ($0.id.lowercased().hasSuffix("_internet") || $0.id.lowercased().hasSuffix("_wan"))
        }
        let internetOk: Bool? = internetChecks.isEmpty ? nil : internetChecks.contains(where: \.isOn)

        // Clients
        let clients: [NetworkClient] = entities.values.compactMap { e in
            guard e.domain == "device_tracker" else { return nil }
            let srcType = (e.str("source_type") ?? "").lowercased()
            let trkType = (e.str("tracking_type") ?? "").lowercased()
            guard srcType == "router" || trkType == "connection" else { return nil }
            let macLow = e.str("mac")?.lowercased()
            if hwTrackerIds.contains(e.id) || (macLow != nil && hwMacs.contains(macLow!)) { return nil }

            let online = e.state.caseInsensitiveCompare("home") == .orderedSame
            let apMac = e.str("ap_mac")?.nilIfBlank
            let apNode = apMac.flatMap { nodeByMac[$0.lowercased()] }
            let displayName = e.name.nilIfBlank ?? e.str("host_name") ?? prettifySlug(e.slug)
            let hostName = e.str("host_name")?.nilIfBlank
            let slugs = [e.slug.lowercased(), slugify(hostName), slugify(displayName)].compactMap { $0 }

            return NetworkClient(
                entityId: e.id,
                name: displayName,
                online: online,
                ip: e.str("ip")?.nilIfBlank,
                mac: e.str("mac")?.nilIfBlank,
                hostName: hostName,
                vendor: e.str("oui")?.nilIfBlank,
                apSlug: apNode?.slug,
                apName: apNode?.name,
                essid: e.str("essid")?.nilIfBlank,
                radioBand: classifyRadioBand(apMac: apMac, radio: e.str("radio"), radioProto: e.str("radio_proto")),
                radioProto: friendlyWifiGen(e.str("radio_proto")),
                isGuest: (e.str("is_guest") ?? "").caseInsensitiveCompare("true") == .orderedSame,
                rxMbps: slugs.compactMap { clientRxRate[$0] }.first,
                txMbps: slugs.compactMap { clientTxRate[$0] }.first,
                linkSpeedMbps: slugs.compactMap { linkSpeedBySlug[$0] }.first
            )
        }.sorted {
            if $0.online != $1.online { return $0.online }
            return $0.name.lowercased() < $1.name.lowercased()
        }

        let clientDown = clients.filter(\.online).compactMap(\.rxMbps).nilIfEmptySum()
        let clientUp = clients.filter(\.online).compactMap(\.txMbps).nilIfEmptySum()
        let throughput: ThroughputSummary = {
            if bestDown != nil || bestUp != nil {
                return ThroughputSummary(
                    downloadMbps: bestDown?.mbps,
                    uploadMbps: bestUp?.mbps,
                    isLiveRate: true,
                    speedtestDownMbps: stDown,
                    speedtestUpMbps: stUp,
                    sourceLabel: bestDown?.label ?? bestUp?.label ?? "WAN Live"
                )
            }
            if clientDown != nil || clientUp != nil {
                return ThroughputSummary(
                    downloadMbps: clientDown,
                    uploadMbps: clientUp,
                    isLiveRate: true,
                    speedtestDownMbps: stDown,
                    speedtestUpMbps: stUp,
                    sourceLabel: "Active Clients"
                )
            }
            if stDown != nil || stUp != nil {
                return ThroughputSummary(
                    downloadMbps: stDown,
                    uploadMbps: stUp,
                    isLiveRate: false,
                    speedtestDownMbps: stDown,
                    speedtestUpMbps: stUp,
                    sourceLabel: "Speedtest"
                )
            }
            return ThroughputSummary()
        }()

        let nodesWithCounts: [NetworkNode] = linkedNodes.map { n in
            var copy = n
            switch n.kind {
            case .accessPoint:
                copy.trackedClientCount = clients.filter { $0.online && $0.apSlug == n.slug }.count
            case .switch:
                copy.trackedClientCount = (n.slug == primarySwitch?.slug) ? clients.filter { $0.online && $0.radioBand == .wired }.count : 0
            case .gateway:
                copy.trackedClientCount = primarySwitch == nil ? clients.filter { $0.online && $0.radioBand == .wired }.count : 0
            }
            if n.kind == .gateway && throughput.isLiveRate {
                copy.rxMbps = throughput.downloadMbps
                copy.txMbps = throughput.uploadMbps
            }
            return copy
        }

        return NetworkSnapshot(
            nodes: nodesWithCounts,
            ssids: ssids,
            poePorts: poePorts,
            firewallRules: firewallRules,
            clients: clients,
            wanMetrics: wanMetrics,
            internetOk: internetOk,
            throughput: throughput
        )
    }

    public static func normalizeRateToMbps(_ value: Double, unit: String) -> Double? {
        guard value.isFinite, value >= 0 else { return nil }
        switch unit.trimmingCharacters(in: .whitespacesAndNewlines) {
        case "bit/s", "bps", "b/s": return value / 1_000_000.0
        case "kbit/s", "kbps", "Kbps", "kb/s", "Kb/s": return value / 1_000.0
        case "Mbit/s", "Mbps", "Mb/s", "mbps", "mbit/s": return value
        case "Gbit/s", "Gbps", "Gb/s", "gbps", "gbit/s": return value * 1_000.0
        case "B/s", "Bytes/s", "bytes/s": return value * 8.0 / 1_000_000.0
        case "kB/s", "KB/s": return value * 8.0 / 1_000.0
        case "KiB/s": return value * 8.192 / 1_000.0
        case "MB/s": return value * 8.0
        case "MiB/s": return value * 8.388608
        case "GB/s": return value * 8_000.0
        case "GiB/s": return value * 8_589.934592
        default: return nil
        }
    }

    public static func normalizeDataSizeToMb(_ value: Double, unit: String) -> Double? {
        guard value.isFinite, value >= 0 else { return nil }
        switch unit.trimmingCharacters(in: .whitespacesAndNewlines) {
        case "B", "Bytes", "bytes": return value / 1_000_000.0
        case "kB", "KB": return value / 1_000.0
        case "KiB": return value / 1_024.0
        case "MB": return value
        case "MiB": return value * 1.048576
        case "GB": return value * 1_000.0
        case "GiB": return value * 1_073.741824
        case "TB": return value * 1_000_000.0
        case "TiB": return value * 1_099_511.627776
        default: return nil
        }
    }

    public static func formatThroughput(_ mbps: Double) -> (value: String, unit: String) {
        let clean = max(mbps, 0.0)
        if clean >= 1000.0 { return (String(format: "%.2f", clean / 1000.0), "Gbps") }
        if clean >= 100.0 { return ("\(Int(clean.rounded()))", "Mbps") }
        if clean >= 1.0 { return (String(format: "%.1f", clean), "Mbps") }
        if clean >= 0.001 { return ("\(Int((clean * 1000.0).rounded()))", "kbps") }
        return ("0", "kbps")
    }

    public static func classifyRadioBand(apMac: String?, radio: String?, radioProto: String?) -> RadioBand {
        guard let apMac, !apMac.isEmpty else { return .wired }
        let r = (radio ?? "").lowercased()
        let p = (radioProto ?? "").lowercased()
        if r.contains("6e") || r.contains("6g") || p.contains("6e") || p == "be" { return .wifi6 }
        if r == "na" || r.contains("5g") || ["na", "ac", "ax"].contains(p) { return .wifi5 }
        return .wifi24
    }

    public static func friendlyWifiGen(_ proto: String?) -> String? {
        switch (proto ?? "").lowercased() {
        case "be": return "Wi-Fi 7"
        case "ax": return "Wi-Fi 6"
        case "ac": return "Wi-Fi 5"
        case "ng", "na", "n": return "Wi-Fi 4"
        default: return nil
        }
    }

    private static func buildNode(slug: String, entities: [String: Entity]) -> NetworkNode? {
        let stateEnt = entities["sensor.\(slug)_state"]
        let cpuEnt = entities["sensor.\(slug)_cpu_utilization"]
        let memEnt = entities["sensor.\(slug)_memory_utilization"]
        let uptimeEnt = entities["sensor.\(slug)_uptime"]
        let uplinkEnt = entities["sensor.\(slug)_uplink_mac"]
        let clientsEnt = entities["sensor.\(slug)_clients"]?.available == true ? entities["sensor.\(slug)_clients"] : nil
        let ledEnt = entities["light.\(slug)_led"]?.available == true ? entities["light.\(slug)_led"] : nil
        let restartEnt = entities["button.\(slug)_restart"].flatMap { $0.state != "unavailable" ? $0 : nil }
        let updateEnt = entities["update.\(slug)_firmware"] ?? entities["update.\(slug)"]
        let trackerEnt = entities["device_tracker.\(slug)"]

        if stateEnt == nil && cpuEnt == nil && memEnt == nil && uptimeEnt == nil && restartEnt == nil { return nil }
        let isNetwork = stateEnt.map { nodeStateValues.contains($0.state.lowercased()) } ?? false
            || uplinkEnt != nil || ledEnt != nil || isLikelyHardwareSlug(slug) || (updateEnt != nil && restartEnt != nil)
        if !isNetwork { return nil }

        let temps: [(String, Double)] = entities.values
            .filter { $0.domain == "sensor" && $0.available && $0.slug.lowercased().hasPrefix("\(slug)_") && $0.id.lowercased().contains("temperature") }
            .compactMap { e in
                guard let v = Double(e.state) else { return nil }
                let label = e.name.replacingOccurrences(of: " Temperature", with: "", options: .caseInsensitive).trimmingCharacters(in: .whitespacesAndNewlines)
                let cVal = HouseUnits.tempToC(v, entityUnit: e.str("unit_of_measurement"), haDefaultIsF: false)
                return (label.isEmpty ? "Temp" : label, cVal)
            }
            .sorted { $0.0 < $1.0 }

        let rawName = (stateEnt?.name ?? cpuEnt?.name ?? uptimeEnt?.name ?? restartEnt?.name ?? updateEnt?.name ?? prettifySlug(slug))
            .replacingOccurrences(of: " State", with: "", options: .caseInsensitive)
            .replacingOccurrences(of: " CPU utilization", with: "", options: .caseInsensitive)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let name = rawName.isEmpty ? prettifySlug(slug) : rawName
        let kind: NetworkNodeKind = {
            let blob = "\(slug) \(name)".lowercased()
            if gatewayTokens.contains(where: { blob.contains($0) }) { return .gateway }
            if switchTokens.contains(where: { blob.contains($0) }) { return .switch }
            return .accessPoint
        }()
        let stateText = stateEnt?.available == true ? stateEnt!.state : ((cpuEnt?.available == true || uptimeEnt?.available == true) ? "connected" : "unknown")
        let online = onlineNodeStates.contains(stateText.lowercased()) || (stateEnt == nil && (cpuEnt?.available == true || uptimeEnt?.available == true))

        return NetworkNode(
            slug: slug,
            name: name,
            kind: kind,
            stateText: stateText,
            online: online,
            mac: trackerEnt?.str("mac")?.nilIfBlank,
            ip: trackerEnt?.str("ip")?.nilIfBlank,
            cpuPct: cpuEnt.flatMap { $0.available ? Double($0.state) : nil },
            memPct: memEnt.flatMap { $0.available ? Double($0.state) : nil },
            uptimeIso: uptimeEnt.flatMap { $0.available ? $0.state : nil },
            uplinkMac: uplinkEnt.flatMap { $0.available ? $0.state : nil },
            parentSlug: nil,
            clientCount: clientsEnt.flatMap { Double($0.state) }.map { Int($0.rounded()) },
            trackedClientCount: 0,
            temperatures: temps,
            ledLight: ledEnt,
            restartButton: restartEnt,
            updateEntity: updateEnt
        )
    }

    private static func isLikelyHardwareSlug(_ s: String) -> Bool {
        let low = s.lowercased()
        return gatewayTokens.contains(where: { low.contains($0) })
            || switchTokens.contains(where: { low.contains($0) })
            || low.hasPrefix("u6_") || low.hasPrefix("u7_") || low.hasPrefix("uap_") || low.hasPrefix("ap_")
    }

    private static func isWanThroughput(obj: String, nameLow: String, gatewaySlugs: Set<String>) -> Bool {
        let blob = "\(obj) \(nameLow)"
        if gatewaySlugs.contains(where: { $0.count >= 3 && (obj.hasPrefix("\($0)_") || obj.contains("_\($0)_")) }) {
            return true
        }
        return wanThroughputTokens.contains(where: { blob.contains($0) })
    }

    private static func classifyDirection(obj: String, nameLow: String) -> Int {
        let tokens = Set("\(obj) \(nameLow)".split(whereSeparator: { !$0.isLetter && !$0.isNumber }).map(String.init))
        let isDown = tokens.contains(where: { downTokens.contains($0) }) || obj.hasSuffix("_rx") || obj.hasSuffix("_down") || obj.contains("download")
        let isUp = tokens.contains(where: { upTokens.contains($0) }) || obj.hasSuffix("_tx") || obj.hasSuffix("_up") || obj.contains("upload")
        if isDown && !isUp { return 1 }
        if isUp && !isDown { return 2 }
        return 0
    }

    private static func scoreWan(obj: String, nameLow: String, gatewaySlugs: Set<String>) -> Int {
        var score = 10
        let blob = "\(obj) \(nameLow)"
        if blob.contains("wan") { score += 50 }
        if blob.contains("wan2") { score -= 12 }
        if blob.contains("internet") { score += 40 }
        if blob.contains("throughput") || blob.contains("bandwidth") || blob.contains("rate") { score += 25 }
        if gatewaySlugs.contains(where: { $0.count >= 3 && obj.hasPrefix("\($0)_") }) { score += 30 }
        return score
    }

    private static func extractClientBase(obj: String, suffixes: [String]) -> String? {
        guard let suf = suffixes.first(where: { obj.hasSuffix($0) }) else { return nil }
        let base = String(obj.dropLast(suf.count))
        if base.isEmpty || base.contains("wan") || base.contains("internet") || base.contains("upnp") { return nil }
        return base
    }

    private static func slugify(_ raw: String?) -> String? {
        guard let raw else { return nil }
        let out = raw.lowercased().map { ($0.isLetter || $0.isNumber) ? $0 : "_" }
        let joined = String(out).trimmingCharacters(in: CharacterSet(charactersIn: "_"))
        return joined.isEmpty ? nil : joined
    }

    private static func stripTrailingDigitsSuffix(_ s: String) -> String {
        var parts = s.split(separator: "_")
        if let last = parts.last, last.allSatisfy(\.isNumber), parts.count > 1 {
            parts.removeLast()
        }
        return parts.joined(separator: "_")
    }

    private static func prettifySlug(_ slug: String) -> String {
        slug.split(separator: "_").map { w in
            let s = String(w)
            if ["udm", "usw", "poe", "iw", "wan"].contains(s.lowercased()) { return s.uppercased() }
            return s.prefix(1).uppercased() + s.dropFirst()
        }.joined(separator: " ")
    }
}

private extension Array where Element == Double {
    func nilIfEmptySum() -> Double? {
        isEmpty ? nil : reduce(0, +)
    }
}

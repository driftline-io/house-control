package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

/* ========================================================================== */
/* NETWORK / UNIFI AUTO-DISCOVERY MODEL (100% generic across HA setups)       */
/* ========================================================================== */

enum class NetworkNodeKind(val label: String, val icon: String, val sortOrder: Int) {
    GATEWAY("GATEWAY", "router-network", 0),
    SWITCH("SWITCH", "lan", 1),
    ACCESS_POINT("ACCESS POINT", "access-point-network", 2),
}

enum class RadioBand(val label: String, val shortLabel: String, val colorHex: Long) {
    WIRED("Wired Ethernet", "Wired", 0xFF8B5CF6),
    WIFI_24("2.4 GHz Wi-Fi", "2.4 GHz", 0xFF1684C4),
    WIFI_5("5 GHz Wi-Fi", "5 GHz", 0xFF119B67),
    WIFI_6("6 GHz Wi-Fi", "6 GHz", 0xFFDF840C),
    ;
    val color: Color get() = Color(colorHex)
}

data class NetworkNode(
    val slug: String,
    val name: String,
    val kind: NetworkNodeKind,
    val stateText: String,
    val online: Boolean,
    val mac: String?,
    val ip: String?,
    val cpuPct: Double?,
    val memPct: Double?,
    val uptimeIso: String?,
    val uplinkMac: String?,
    val parentSlug: String?,
    val clientCount: Int?,
    val trackedClientCount: Int,
    val temperatures: List<Pair<String, Double>>,
    val ledLight: Entity?,
    val restartButton: Entity?,
    val updateEntity: Entity?,
    val maxLinkSpeedMbps: Int? = null,
    val rxMbps: Double? = null,
    val txMbps: Double? = null,
) {
    val effectiveClientCount: Int
        get() = maxOf(clientCount ?: 0, trackedClientCount)
}

data class WifiSsid(
    val slug: String,
    val name: String,
    val clients: Int?,
    val enabledSwitch: Entity?,
    val qrImageEntity: Entity?,
)

data class PoePortControl(
    val id: String,
    val label: String,
    val deviceName: String,
    val powerWatts: Double?,
    val powerCycleButton: Entity?,
    val poeSwitch: Entity?,
)

data class NetworkClient(
    val entityId: String,
    val name: String,
    val online: Boolean,
    val ip: String?,
    val mac: String?,
    val hostName: String?,
    val vendor: String?,
    val apMac: String? = null,
    val apSlug: String? = null,
    val apName: String? = null,
    val essid: String? = null,
    val radioBand: RadioBand = RadioBand.WIRED,
    val radioProto: String? = null,
    val isGuest: Boolean = false,
    val rxMbps: Double? = null,
    val txMbps: Double? = null,
    val totalRxMb: Double? = null,
    val totalTxMb: Double? = null,
    val linkSpeedMbps: Int? = null,
) {
    val combinedLiveMbps: Double get() = (rxMbps ?: 0.0) + (txMbps ?: 0.0)
    val combinedTotalMb: Double get() = (totalRxMb ?: 0.0) + (totalTxMb ?: 0.0)
}

data class WanMetric(
    val label: String,
    val value: String,
    val unit: String,
    val healthy: Boolean = true,
)

data class ThroughputSample(
    val epochSec: Double,
    val downloadMbps: Double,
    val uploadMbps: Double,
)

data class ThroughputSummary(
    val downloadMbps: Double? = null,
    val uploadMbps: Double? = null,
    val downloadEntityId: String? = null,
    val uploadEntityId: String? = null,
    val downloadUnit: String = "",
    val uploadUnit: String = "",
    val isLiveRate: Boolean = false,
    val speedtestDownMbps: Double? = null,
    val speedtestUpMbps: Double? = null,
    val totalRxGb: Double? = null,
    val totalTxGb: Double? = null,
    val sourceLabel: String? = null,
) {
    val hasThroughput: Boolean get() = downloadMbps != null || uploadMbps != null
    val hasAnyBandwidthData: Boolean
        get() = hasThroughput || speedtestDownMbps != null || speedtestUpMbps != null ||
            totalRxGb != null || totalTxGb != null
}

data class NetworkSnapshot(
    val nodes: List<NetworkNode>,
    val ssids: List<WifiSsid>,
    val poePorts: List<PoePortControl>,
    val firewallRules: List<Entity>,
    val clients: List<NetworkClient>,
    val wanMetrics: List<WanMetric>,
    val internetOk: Boolean?,
    val throughput: ThroughputSummary = ThroughputSummary(),
) {
    val hasAnyData: Boolean
        get() = nodes.isNotEmpty() || ssids.isNotEmpty() || poePorts.isNotEmpty() ||
            clients.isNotEmpty() || wanMetrics.isNotEmpty() || throughput.hasAnyBandwidthData

    val onlineNodes: Int get() = nodes.count { it.online }
    val totalWifiClients: Int get() = ssids.sumOf { it.clients ?: 0 }
    val onlineClients: Int get() = clients.count { it.online }
    val updatesPending: Int get() = nodes.count { n ->
        val u = n.updateEntity
        u != null && u.on && u.str("latest_version") != u.str("installed_version")
    }
    val totalPoeWatts: Double? get() {
        val ws = poePorts.mapNotNull { it.powerWatts }
        return if (ws.isEmpty()) null else ws.sum()
    }

    /** Online clients sorted by live bandwidth (or cumulative transfer if live rates are unavailable). */
    val topTalkers: List<NetworkClient> get() {
        val live = clients.filter { it.online && it.combinedLiveMbps > 0.005 }
            .sortedByDescending { it.combinedLiveMbps }
        if (live.isNotEmpty()) return live.take(5)
        return clients.filter { it.online && it.combinedTotalMb > 0.5 }
            .sortedByDescending { it.combinedTotalMb }
            .take(5)
    }

    val hasClientBandwidth: Boolean
        get() = clients.any { it.rxMbps != null || it.txMbps != null || it.totalRxMb != null || it.totalTxMb != null }

    /** Online client counts grouped by connection band (Wired / 2.4 GHz / 5 GHz / 6 GHz). */
    val bandBreakdown: List<Pair<RadioBand, Int>> get() {
        val online = clients.filter { it.online }
        return RadioBand.entries.mapNotNull { band ->
            val count = online.count { it.radioBand == band }
            if (count > 0) band to count else null
        }
    }

    /** Top hardware manufacturers across online tracked clients. */
    val topVendors: List<Pair<String, Int>> get() = clients
        .asSequence()
        .filter { it.online && !it.vendor.isNullOrBlank() }
        .groupingBy { normalizeVendorName(it.vendor!!) }
        .eachCount()
        .entries
        .sortedByDescending { it.value }
        .take(6)
        .map { it.key to it.value }
}

private val VENDOR_SUFFIX_REGEX = Regex(
    ",?\\s*(Inc\\.?|Corp\\.?|Corporation|Co\\.,?\\s*Ltd\\.?|Ltd\\.?|LLC|GmbH|Technologies|Technology|Electronics)$",
    RegexOption.IGNORE_CASE,
)
private val WIFI_5_PROTOS = setOf("na", "ac", "ax")

private fun normalizeVendorName(raw: String): String {
    val trimmed = raw.trim()
        .replace(VENDOR_SUFFIX_REGEX, "")
        .trim()
    return trimmed.ifBlank { raw.trim() }
}

internal fun classifyRadioBand(apMac: String?, radio: String?, radioProto: String?): RadioBand {
    if (apMac.isNullOrBlank()) return RadioBand.WIRED
    val r = radio?.trim()?.lowercase().orEmpty()
    val p = radioProto?.trim()?.lowercase().orEmpty()
    return when {
        "6e" in r || "6g" in r || "6e" in p || p == "be" -> RadioBand.WIFI_6
        r == "na" || "5g" in r || p in WIFI_5_PROTOS -> RadioBand.WIFI_5
        else -> RadioBand.WIFI_24
    }
}

internal fun friendlyWifiGen(radioProto: String?): String? = when (radioProto?.trim()?.lowercase()) {
    "be" -> "Wi-Fi 7"
    "ax" -> "Wi-Fi 6"
    "ac" -> "Wi-Fi 5"
    "ng", "na", "n" -> "Wi-Fi 4"
    else -> null
}

object NetworkDiscovery {

    private val GATEWAY_TOKENS = listOf("udm", "ugw", "uxg", "ucg", "usg", "dream", "gateway", "router", "opnsense", "pfsense", "edgerouter")
    private val SWITCH_TOKENS = listOf("usw", "switch", "_poe", "poe_", "flex_mini", "aggregation", "pro_max")
    private val NODE_STATE_VALUES = setOf("connected", "disconnected", "adopting", "upgrading", "provisioning", "isolated", "online", "offline")
    private val ONLINE_NODE_STATES = setOf("connected", "online", "upgrading", "provisioning")
    private val EXCLUDED_TELEMETRY_TOKENS = listOf(
        "wind", "tesla", "ev_", "_ev", "solar", "battery", "backup", "free_memory",
        "disk_", "storage", "printer", "washing_machine", "spin_speed", "fan_speed",
        "mobile_rx", "mobile_tx", "app_rx", "app_tx", "total_rx_gb", "total_tx_gb",
    )
    private val WAN_THROUGHPUT_TOKENS = listOf(
        "wan", "internet", "gateway", "udm", "ucg", "uxg", "usg", "unifi", "router",
        "modem", "opnsense", "pfsense", "upnp", "igd", "throughput", "bandwidth",
        "download_rate", "upload_rate", "b_received", "b_sent", "kib_s", "mib_s",
    )
    private val TRAFFIC_DOWN_TOKENS = setOf("download", "down", "rx", "receive", "received", "inbound", "ingress", "in")
    private val TRAFFIC_UP_TOKENS = setOf("upload", "up", "tx", "transmit", "transmitted", "sent", "outbound", "egress", "out")
    private val CLIENT_RX_SUFFIXES = listOf("_rx_rate", "_download_rate", "_rx_throughput", "_rx_bytes", "_rx")
    private val CLIENT_TX_SUFFIXES = listOf("_tx_rate", "_upload_rate", "_tx_throughput", "_tx_bytes", "_tx")

    private val SSID_QR_INDEX_REGEX = Regex("_\\d+$")
    private val SSID_NAME_SUFFIX_REGEX = Regex("\\s+(Clients|Enabled|QR code)$", RegexOption.IGNORE_CASE)
    private val POE_NAME_SUFFIX_REGEX = Regex("\\s*(Power cycle|PoE power|PoE)$", RegexOption.IGNORE_CASE)
    private val WAN_PROVIDER_REGEX = Regex(".*?(Cloudflare|Google|Microsoft)", RegexOption.IGNORE_CASE)
    private val WAN_LATENCY_REGEX = Regex("\\s*WAN2?\\s*Latency", RegexOption.IGNORE_CASE)
    private val LINK_SPEED_SUFFIX_REGEX = Regex("_(?:wi_fi_)?link_speed(?:_\\d+)?$")
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
    private val AP_SLUG_PREFIX_REGEX = Regex("^(u6|u7|uap|ap)_")
    private val TEMP_PREFIX_REGEX = Regex(".*?(CPU|PHY|Local|Board|System)\\s*Temperature", RegexOption.IGNORE_CASE)
    private val TEMP_WORD_REGEX = Regex("\\s*Temperature", RegexOption.IGNORE_CASE)
    private val NODE_NAME_SUFFIX_REGEX = Regex("\\s+(State|CPU utilization|Memory utilization|Uptime|Restart|Firmware)$", RegexOption.IGNORE_CASE)

    fun discover(entities: Map<String, Entity>): NetworkSnapshot {
        // 1. Discover network infrastructure hardware nodes (gateways, switches, APs)
        val primarySlugs = LinkedHashSet<String>()
        for (e in entities.values) {
            val slug = e.id.substringAfter('.').lowercase()
            when {
                e.domain == "sensor" && slug.endsWith("_cpu_utilization") ->
                    primarySlugs += slug.removeSuffix("_cpu_utilization")
                e.domain == "sensor" && slug.endsWith("_memory_utilization") ->
                    primarySlugs += slug.removeSuffix("_memory_utilization")
                e.domain == "sensor" && slug.endsWith("_uptime") && e.str("device_class") == "timestamp" ->
                    primarySlugs += slug.removeSuffix("_uptime")
                e.domain == "sensor" && slug.endsWith("_state") && e.state.lowercase() in NODE_STATE_VALUES ->
                    primarySlugs += slug.removeSuffix("_state")
            }
        }
        // Also pick up nodes that have an uplink_mac + restart button even if CPU/memory sensors are absent
        for (e in entities.values) {
            if (e.domain == "sensor" && e.id.substringAfter('.').lowercase().endsWith("_uplink_mac")) {
                val base = e.id.substringAfter('.').lowercase().removeSuffix("_uplink_mac")
                val hasSibling = entities["sensor.${base}_state"] != null ||
                    entities["sensor.${base}_uptime"] != null ||
                    entities["button.${base}_restart"] != null
                if (hasSibling) primarySlugs += base
            }
        }

        val rawNodes = primarySlugs
            .filter { it.isNotBlank() }
            .mapNotNull { slug -> buildNode(slug, entities) }
            .sortedWith(compareBy<NetworkNode> { it.kind.sortOrder }.thenBy { it.name.lowercase() })

        val nodeSlugSet = rawNodes.map { it.slug }.toSet()
        val nodeByMac = rawNodes.mapNotNull { n -> n.mac?.lowercase()?.let { it to n } }.toMap()
        val hwTrackerIds = rawNodes.map { "device_tracker.${it.slug}" }.toSet()
        val hwMacs = nodeByMac.keys

        // Resolve parent topology links via uplinkMac -> node MAC (with sensible kind-based fallback)
        val primaryGateway = rawNodes.firstOrNull { it.kind == NetworkNodeKind.GATEWAY }
        val primarySwitch = rawNodes.firstOrNull { it.kind == NetworkNodeKind.SWITCH }
        val linkedNodes = rawNodes.map { n ->
            val resolvedParent = n.uplinkMac?.lowercase()?.let { nodeByMac[it]?.slug }
                ?.takeIf { it != n.slug }
                ?: when (n.kind) {
                    NetworkNodeKind.GATEWAY -> null
                    NetworkNodeKind.SWITCH -> primaryGateway?.slug
                    NetworkNodeKind.ACCESS_POINT -> primarySwitch?.slug ?: primaryGateway?.slug
                }
            n.copy(parentSlug = resolvedParent)
        }

        // 2. Discover Wi-Fi SSIDs / WLANs
        val ssidCandidates = LinkedHashSet<String>()
        for (e in entities.values) {
            if (!e.available) continue
            val obj = e.id.substringAfter('.').lowercase()
            if (e.domain == "sensor" && obj.endsWith("_clients")) {
                val base = obj.removeSuffix("_clients")
                if (base !in nodeSlugSet && !isLikelyHardwareSlug(base)) {
                    ssidCandidates += base
                }
            }
            if (e.domain == "image" && obj.endsWith("_qr_code")) {
                val base = obj.removeSuffix("_qr_code").replace(SSID_QR_INDEX_REGEX, "")
                if (base !in nodeSlugSet) ssidCandidates += base
            }
        }
        val ssids = ssidCandidates.mapNotNull { base ->
            val clientEnt = entities["sensor.${base}_clients"]?.takeIf { it.available }
                ?: entities["sensor.$base"]?.takeIf { it.available && it.num() != null }
            val swEnt = entities["switch.${base}_enabled"]?.takeIf { it.available }
                ?: entities["switch.$base"]?.takeIf { it.available }
            val qrEnt = entities.values.firstOrNull {
                it.domain == "image" && it.available &&
                    it.id.substringAfter('.').lowercase().startsWith("${base}_qr_code")
            }
            if (clientEnt == null && swEnt == null && qrEnt == null) return@mapNotNull null
            val rawName = (clientEnt?.name ?: swEnt?.name ?: qrEnt?.name ?: base)
                .replace(SSID_NAME_SUFFIX_REGEX, "")
                .trim()
                .ifBlank { prettifySlug(base) }
            WifiSsid(
                slug = base,
                name = rawName,
                clients = clientEnt?.num()?.roundToInt(),
                enabledSwitch = swEnt,
                qrImageEntity = qrEnt,
            )
        }.sortedByDescending { it.clients ?: -1 }

        // 3. Discover active PoE port controls
        val poePowerByPort = entities.values
            .filter { it.domain == "sensor" && it.available && it.id.substringAfter('.').lowercase().endsWith("_poe_power") }
            .associateBy { it.id.substringAfter('.').lowercase().removeSuffix("_poe_power") }
        val poeSwitchByPort = entities.values
            .filter { it.domain == "switch" && it.available && it.id.substringAfter('.').lowercase().endsWith("_poe") }
            .associateBy { it.id.substringAfter('.').lowercase().removeSuffix("_poe") }
        val poeCycleByPort = entities.values
            .filter { it.domain == "button" && it.state != "unavailable" && it.id.substringAfter('.').lowercase().endsWith("_power_cycle") }
            .associateBy { it.id.substringAfter('.').lowercase().removeSuffix("_power_cycle") }

        val poePortKeys = (poePowerByPort.keys + poeSwitchByPort.keys + poeCycleByPort.keys).sorted()
        val poePorts = poePortKeys.map { key ->
            val btn = poeCycleByPort[key]
            val pwr = poePowerByPort[key]
            val sw = poeSwitchByPort[key]
            val ownerNode = linkedNodes.firstOrNull { key.startsWith("${it.slug}_") }
            val devName = ownerNode?.name ?: prettifySlug(key.substringBefore("_port_"))
            val shortPort = (btn?.name ?: pwr?.name ?: sw?.name ?: prettifySlug(key))
                .replace(POE_NAME_SUFFIX_REGEX, "")
                .trim()
                .ifBlank { prettifySlug(key.removePrefix("${ownerNode?.slug.orEmpty()}_")) }
            PoePortControl(
                id = key,
                label = shortPort,
                deviceName = devName,
                powerWatts = pwr?.num(),
                powerCycleButton = btn,
                poeSwitch = sw,
            )
        }

        // 4. Discover available firewall / routing switches (deduplicated by friendly name)
        val seenRuleNames = HashSet<String>()
        val firewallRules = entities.values
            .filter { e ->
                e.domain == "switch" && e.available && (
                    "unifi_network_" in e.id.lowercase() ||
                        "firewall" in e.id.lowercase() ||
                        "port_forward" in e.id.lowercase() ||
                        "reverse_proxy" in e.id.lowercase()
                    )
            }
            .sortedBy { it.id }
            .filter { seenRuleNames.add(it.name.lowercase()) }

        // 5. Discover WAN latency / speedtest / live throughput / internet health sensors
        val wanMetrics = mutableListOf<WanMetric>()
        var speedtestDownMbps: Double? = null
        var speedtestUpMbps: Double? = null
        var speedtestDownId: String? = null
        var speedtestUpId: String? = null
        var speedtestDownUnit = ""
        var speedtestUpUnit = ""

        data class RateCandidate(val entity: Entity, val mbps: Double, val score: Int, val label: String)
        val wanDownCandidates = mutableListOf<RateCandidate>()
        val wanUpCandidates = mutableListOf<RateCandidate>()
        var wanTotalRxGb: Double? = null
        var wanTotalTxGb: Double? = null

        val gatewaySlugs = linkedNodes.filter { it.kind == NetworkNodeKind.GATEWAY }.map { it.slug }.toSet()

        entities.values
            .filter { e -> e.domain == "sensor" && e.available }
            .sortedBy { it.id }
            .forEach { e ->
                val low = e.id.lowercase()
                val obj = low.substringAfter('.')
                val nameLow = e.name.lowercase()
                val num = e.num() ?: return@forEach
                val unit = e.str("unit_of_measurement").orEmpty()
                val dc = e.str("device_class").orEmpty().lowercase()

                if (isExcludedTelemetrySensor(obj, nameLow)) return@forEach

                when {
                    "wan" in low && "latency" in low -> {
                        val label = e.name
                            .replace(WAN_PROVIDER_REGEX, "$1")
                            .replace(WAN_LATENCY_REGEX, " WAN")
                            .trim()
                            .ifBlank { e.name }
                        wanMetrics += WanMetric(label, "${num.roundToInt()}", unit.ifBlank { "ms" }, healthy = num < 100.0)
                    }
                    "speedtest" in low || "speed_test" in low -> {
                        val rateMbps = normalizeRateToMbps(num, unit)
                        when {
                            "download" in low || "down" in low -> {
                                val mbps = rateMbps ?: num
                                if (speedtestDownMbps == null) {
                                    speedtestDownMbps = mbps
                                    speedtestDownId = e.id
                                    speedtestDownUnit = unit.ifBlank { "Mbit/s" }
                                }
                                wanMetrics += WanMetric("Download", formatThroughput(mbps).first, formatThroughput(mbps).second)
                            }
                            "upload" in low || "up" in low -> {
                                val mbps = rateMbps ?: num
                                if (speedtestUpMbps == null) {
                                    speedtestUpMbps = mbps
                                    speedtestUpId = e.id
                                    speedtestUpUnit = unit.ifBlank { "Mbit/s" }
                                }
                                wanMetrics += WanMetric("Upload", formatThroughput(mbps).first, formatThroughput(mbps).second)
                            }
                            "ping" in low -> {
                                wanMetrics += WanMetric("Ping", "${num.roundToInt()}", unit.ifBlank { "ms" }, healthy = num < 100.0)
                            }
                        }
                    }
                    !isLinkSpeedSensor(obj) -> {
                        val rateMbps = if (dc == "data_rate" || isDataRateUnit(unit)) normalizeRateToMbps(num, unit) else null
                        val sizeMb = if (rateMbps == null && (dc == "data_size" || isDataSizeUnit(unit))) normalizeDataSizeToMb(num, unit) else null
                        val isWanish = isWanOrGatewayThroughput(obj, nameLow, gatewaySlugs)
                        if (rateMbps != null && isWanish) {
                            val dir = classifyTrafficDirection(obj, nameLow)
                            val score = scoreWanThroughput(obj, nameLow, gatewaySlugs)
                            val srcLabel = if ("wan" in obj || "wan" in nameLow || "internet" in obj) "WAN Live" else "Gateway Live"
                            if (dir == TrafficDir.DOWN) wanDownCandidates += RateCandidate(e, rateMbps, score, srcLabel)
                            if (dir == TrafficDir.UP) wanUpCandidates += RateCandidate(e, rateMbps, score, srcLabel)
                        } else if (sizeMb != null && isWanish) {
                            val dir = classifyTrafficDirection(obj, nameLow)
                            if (dir == TrafficDir.DOWN && wanTotalRxGb == null) wanTotalRxGb = sizeMb / 1024.0
                            if (dir == TrafficDir.UP && wanTotalTxGb == null) wanTotalTxGb = sizeMb / 1024.0
                        }
                    }
                }
            }

        val bestWanDown = wanDownCandidates.maxByOrNull { it.score }
        val bestWanUp = wanUpCandidates.maxByOrNull { it.score }
        if (bestWanDown != null && wanMetrics.none { it.label.equals("Download", true) }) {
            val (v, u) = formatThroughput(bestWanDown.mbps)
            wanMetrics.add(0, WanMetric("Download", v, u))
        }
        if (bestWanUp != null && wanMetrics.none { it.label.equals("Upload", true) }) {
            val (v, u) = formatThroughput(bestWanUp.mbps)
            wanMetrics.add(if (bestWanDown != null) 1 else 0, WanMetric("Upload", v, u))
        }

        val internetChecks = entities.values.filter {
            it.domain == "binary_sensor" && it.available &&
                (it.id.lowercase().endsWith("_internet") || it.id.lowercase().endsWith("_wan"))
        }
        val internetOk = if (internetChecks.isEmpty()) null else internetChecks.any { it.on }

        // Index per-client RX/TX bandwidth sensors and link-speed sensors (official UniFi integration & generic routers)
        val clientRxRateBySlug = HashMap<String, Double>()
        val clientTxRateBySlug = HashMap<String, Double>()
        val clientRxTotalMbBySlug = HashMap<String, Double>()
        val clientTxTotalMbBySlug = HashMap<String, Double>()
        val linkSpeedBySlug = HashMap<String, Int>()

        for (e in entities.values) {
            if (e.domain != "sensor" || !e.available) continue
            val obj = e.id.substringAfter('.').lowercase()
            val num = e.num() ?: continue
            val unit = e.str("unit_of_measurement").orEmpty()
            val dc = e.str("device_class").orEmpty().lowercase()
            if (isExcludedTelemetrySensor(obj, e.name.lowercase())) continue

            if (isLinkSpeedSensor(obj)) {
                val mbps = (normalizeRateToMbps(num, unit.ifBlank { "Mbit/s" }) ?: num).roundToInt()
                if (mbps > 0) {
                    val base = obj.replace(LINK_SPEED_SUFFIX_REGEX, "")
                    linkSpeedBySlug[base] = maxOf(linkSpeedBySlug[base] ?: 0, mbps)
                }
                continue
            }

            val rxBase = extractClientTrafficSlug(obj, isRx = true)
            val txBase = if (rxBase == null) extractClientTrafficSlug(obj, isRx = false) else null
            val base = rxBase ?: txBase ?: continue
            if (base in nodeSlugSet) continue

            val rateMbps = if (dc == "data_rate" || isDataRateUnit(unit)) normalizeRateToMbps(num, unit) else null
            val sizeMb = if (rateMbps == null && (dc == "data_size" || isDataSizeUnit(unit))) normalizeDataSizeToMb(num, unit) else null
            if (rxBase != null) {
                if (rateMbps != null) clientRxRateBySlug[base] = rateMbps
                else if (sizeMb != null) clientRxTotalMbBySlug[base] = sizeMb
            } else if (txBase != null) {
                if (rateMbps != null) clientTxRateBySlug[base] = rateMbps
                else if (sizeMb != null) clientTxTotalMbBySlug[base] = sizeMb
            }
        }

        // 6. Discover router-tracked network clients (excluding infrastructure hardware nodes themselves)
        val clients = entities.values
            .filter { e ->
                if (e.domain != "device_tracker") return@filter false
                val isRouter = e.str("source_type").equals("router", true) || e.str("tracking_type").equals("connection", true)
                if (!isRouter) return@filter false
                val macLow = e.str("mac")?.lowercase()
                e.id !in hwTrackerIds && (macLow == null || macLow !in hwMacs)
            }
            .map { e ->
                val online = e.state.equals("home", ignoreCase = true)
                val apMac = e.str("ap_mac")?.takeIf { it.isNotBlank() }
                val apNode = apMac?.lowercase()?.let { nodeByMac[it] }
                val radio = e.str("radio")
                val proto = e.str("radio_proto")
                val displayName = e.name.ifBlank { e.str("host_name") ?: prettifySlug(e.id.substringAfter('.')) }
                val hostName = e.str("host_name")?.takeIf { it.isNotBlank() }
                val candidateSlugs = listOfNotNull(
                    e.id.substringAfter('.').lowercase(),
                    slugify(hostName),
                    slugify(displayName),
                ).distinct()

                val rxMbps = candidateSlugs.firstNotNullOfOrNull { clientRxRateBySlug[it] }
                val txMbps = candidateSlugs.firstNotNullOfOrNull { clientTxRateBySlug[it] }
                val totalRxMb = candidateSlugs.firstNotNullOfOrNull { clientRxTotalMbBySlug[it] }
                val totalTxMb = candidateSlugs.firstNotNullOfOrNull { clientTxTotalMbBySlug[it] }
                val linkMbps = candidateSlugs.firstNotNullOfOrNull { linkSpeedBySlug[it] }

                NetworkClient(
                    entityId = e.id,
                    name = displayName,
                    online = online,
                    ip = e.str("ip")?.takeIf { it.isNotBlank() },
                    mac = e.str("mac")?.takeIf { it.isNotBlank() },
                    hostName = hostName,
                    vendor = e.str("oui")?.takeIf { it.isNotBlank() },
                    apMac = apMac,
                    apSlug = apNode?.slug,
                    apName = apNode?.name,
                    essid = e.str("essid")?.takeIf { it.isNotBlank() },
                    radioBand = classifyRadioBand(apMac, radio, proto),
                    radioProto = friendlyWifiGen(proto),
                    isGuest = e.str("is_guest").equals("true", true),
                    rxMbps = rxMbps,
                    txMbps = txMbps,
                    totalRxMb = totalRxMb,
                    totalTxMb = totalTxMb,
                    linkSpeedMbps = linkMbps,
                )
            }
            .sortedWith(compareByDescending<NetworkClient> { it.online }.thenBy { it.name.lowercase() })

        // Aggregate client throughput if no dedicated WAN live throughput sensor exists
        val clientLiveDown = clients.filter { it.online }.mapNotNull { it.rxMbps }.takeIf { it.isNotEmpty() }?.sum()
        val clientLiveUp = clients.filter { it.online }.mapNotNull { it.txMbps }.takeIf { it.isNotEmpty() }?.sum()
        val clientTotalRxGb = clients.mapNotNull { it.totalRxMb }.takeIf { it.isNotEmpty() }?.sum()?.div(1024.0)
        val clientTotalTxGb = clients.mapNotNull { it.totalTxMb }.takeIf { it.isNotEmpty() }?.sum()?.div(1024.0)

        val throughput = when {
            bestWanDown != null || bestWanUp != null -> ThroughputSummary(
                downloadMbps = bestWanDown?.mbps,
                uploadMbps = bestWanUp?.mbps,
                downloadEntityId = bestWanDown?.entity?.id,
                uploadEntityId = bestWanUp?.entity?.id,
                downloadUnit = bestWanDown?.entity?.str("unit_of_measurement").orEmpty(),
                uploadUnit = bestWanUp?.entity?.str("unit_of_measurement").orEmpty(),
                isLiveRate = true,
                speedtestDownMbps = speedtestDownMbps,
                speedtestUpMbps = speedtestUpMbps,
                totalRxGb = wanTotalRxGb ?: clientTotalRxGb,
                totalTxGb = wanTotalTxGb ?: clientTotalTxGb,
                sourceLabel = bestWanDown?.label ?: bestWanUp?.label ?: "WAN Live",
            )
            clientLiveDown != null || clientLiveUp != null -> ThroughputSummary(
                downloadMbps = clientLiveDown,
                uploadMbps = clientLiveUp,
                isLiveRate = true,
                speedtestDownMbps = speedtestDownMbps,
                speedtestUpMbps = speedtestUpMbps,
                totalRxGb = wanTotalRxGb ?: clientTotalRxGb,
                totalTxGb = wanTotalTxGb ?: clientTotalTxGb,
                sourceLabel = "Active Clients",
            )
            speedtestDownMbps != null || speedtestUpMbps != null -> ThroughputSummary(
                downloadMbps = speedtestDownMbps,
                uploadMbps = speedtestUpMbps,
                downloadEntityId = speedtestDownId,
                uploadEntityId = speedtestUpId,
                downloadUnit = speedtestDownUnit,
                uploadUnit = speedtestUpUnit,
                isLiveRate = false,
                speedtestDownMbps = speedtestDownMbps,
                speedtestUpMbps = speedtestUpMbps,
                totalRxGb = wanTotalRxGb ?: clientTotalRxGb,
                totalTxGb = wanTotalTxGb ?: clientTotalTxGb,
                sourceLabel = "Speedtest",
            )
            else -> ThroughputSummary(
                totalRxGb = wanTotalRxGb ?: clientTotalRxGb,
                totalTxGb = wanTotalTxGb ?: clientTotalTxGb,
            )
        }

        // Attach computed per-AP online client counts, max link speed, and gateway throughput onto each hardware node
        val trackedByAp = clients.filter { it.online && it.apSlug != null }.groupingBy { it.apSlug!! }.eachCount()
        val wiredCount = clients.count { it.online && it.radioBand == RadioBand.WIRED }
        val nodesWithCounts = linkedNodes.map { n ->
            val tracked = when (n.kind) {
                NetworkNodeKind.ACCESS_POINT -> trackedByAp[n.slug] ?: 0
                NetworkNodeKind.SWITCH -> if (n.slug == primarySwitch?.slug) wiredCount else 0
                NetworkNodeKind.GATEWAY -> if (primarySwitch == null) wiredCount else 0
            }
            val nodeMaxLink = linkSpeedBySlug.entries
                .filter { (k, _) -> k == n.slug || k.startsWith("${n.slug}_") }
                .maxOfOrNull { it.value }
            val gwRx = if (n.kind == NetworkNodeKind.GATEWAY && throughput.isLiveRate) throughput.downloadMbps else null
            val gwTx = if (n.kind == NetworkNodeKind.GATEWAY && throughput.isLiveRate) throughput.uploadMbps else null
            n.copy(
                trackedClientCount = tracked,
                maxLinkSpeedMbps = nodeMaxLink,
                rxMbps = gwRx,
                txMbps = gwTx,
            )
        }

        return NetworkSnapshot(
            nodes = nodesWithCounts,
            ssids = ssids,
            poePorts = poePorts,
            firewallRules = firewallRules,
            clients = clients,
            wanMetrics = wanMetrics,
            internetOk = internetOk,
            throughput = throughput,
        )
    }

    private enum class TrafficDir { DOWN, UP, UNKNOWN }

    private fun isLinkSpeedSensor(obj: String): Boolean =
        obj.endsWith("_link_speed") || "_link_speed_" in obj || obj.startsWith("link_speed")

    private fun isExcludedTelemetrySensor(obj: String, nameLow: String): Boolean =
        EXCLUDED_TELEMETRY_TOKENS.any { it in obj || it in nameLow }

    private fun isWanOrGatewayThroughput(obj: String, nameLow: String, gatewaySlugs: Set<String>): Boolean {
        val blob = "$obj $nameLow"
        if (gatewaySlugs.any { it.length >= 3 && (obj.startsWith("${it}_") || "_${it}_" in obj) }) return true
        return WAN_THROUGHPUT_TOKENS.any { it in blob }
    }

    private fun classifyTrafficDirection(obj: String, nameLow: String): TrafficDir {
        val tokens = "$obj $nameLow".split(NON_ALNUM_REGEX).filter { it.isNotBlank() }.toSet()
        val isDown = tokens.any { it in TRAFFIC_DOWN_TOKENS } ||
            obj.endsWith("_rx") || obj.endsWith("_down") || "download" in obj || "received" in obj
        val isUp = tokens.any { it in TRAFFIC_UP_TOKENS } ||
            obj.endsWith("_tx") || obj.endsWith("_up") || "upload" in obj || "sent" in obj
        return when {
            isDown && !isUp -> TrafficDir.DOWN
            isUp && !isDown -> TrafficDir.UP
            else -> TrafficDir.UNKNOWN
        }
    }

    private fun scoreWanThroughput(obj: String, nameLow: String, gatewaySlugs: Set<String>): Int {
        var score = 10
        val blob = "$obj $nameLow"
        if ("wan" in blob) score += 50
        if ("wan2" in blob) score -= 12 // Prefer primary WAN over failover WAN2
        if ("internet" in blob) score += 40
        if ("throughput" in blob || "bandwidth" in blob || "rate" in blob) score += 25
        if (gatewaySlugs.any { it.length >= 3 && obj.startsWith("${it}_") }) score += 30
        if ("upnp" in blob || "igd" in blob) score += 20
        if ("_port_" in obj || "_sfp_" in obj) score += 15
        return score
    }

    private fun extractClientTrafficSlug(obj: String, isRx: Boolean): String? {
        val suffixes = if (isRx) CLIENT_RX_SUFFIXES else CLIENT_TX_SUFFIXES
        val match = suffixes.firstOrNull { obj.endsWith(it) } ?: return null
        val base = obj.removeSuffix(match)
        if (base.isBlank() || "wan" in base || "internet" in base || "upnp" in base || "igd" in base) return null
        return base
    }

    private fun slugify(raw: String?): String? = raw?.trim()?.lowercase()
        ?.replace(NON_ALNUM_REGEX, "_")
        ?.trim('_')
        ?.takeIf { it.isNotBlank() }

    private fun isLikelyHardwareSlug(slug: String): Boolean {
        val low = slug.lowercase()
        return GATEWAY_TOKENS.any { it in low } || SWITCH_TOKENS.any { it in low } ||
            AP_SLUG_PREFIX_REGEX.containsMatchIn(low)
    }

    private fun classifyKind(slug: String, name: String): NetworkNodeKind {
        val blob = "${slug.lowercase()} ${name.lowercase()}"
        return when {
            GATEWAY_TOKENS.any { it in blob } -> NetworkNodeKind.GATEWAY
            SWITCH_TOKENS.any { it in blob } -> NetworkNodeKind.SWITCH
            else -> NetworkNodeKind.ACCESS_POINT
        }
    }

    private fun buildNode(slug: String, entities: Map<String, Entity>): NetworkNode? {
        val stateEnt = entities["sensor.${slug}_state"]
        val cpuEnt = entities["sensor.${slug}_cpu_utilization"]
        val memEnt = entities["sensor.${slug}_memory_utilization"]
        val uptimeEnt = entities["sensor.${slug}_uptime"]
        val uplinkEnt = entities["sensor.${slug}_uplink_mac"]
        val clientsEnt = entities["sensor.${slug}_clients"]?.takeIf { it.available }
        val ledEnt = entities["light.${slug}_led"]?.takeIf { it.available }
        val restartEnt = entities["button.${slug}_restart"]?.takeIf { it.state != "unavailable" }
        val updateEnt = entities["update.${slug}_firmware"] ?: entities["update.$slug"]
        val trackerEnt = entities["device_tracker.$slug"]

        if (stateEnt == null && cpuEnt == null && memEnt == null && uptimeEnt == null && restartEnt == null) return null

        val isClearlyNetwork = stateEnt?.state?.lowercase() in NODE_STATE_VALUES ||
            uplinkEnt != null || ledEnt != null || isLikelyHardwareSlug(slug) ||
            (updateEnt != null && restartEnt != null)
        if (!isClearlyNetwork) return null

        val temps = entities.values
            .filter {
                it.domain == "sensor" && it.available &&
                    it.id.substringAfter('.').lowercase().startsWith("${slug}_") &&
                    "temperature" in it.id.lowercase() && it.num() != null
            }
            .map { e ->
                val shortLabel = e.name
                    .replace(TEMP_PREFIX_REGEX, "$1")
                    .replace(TEMP_WORD_REGEX, "")
                    .trim()
                    .ifBlank { "Temp" }
                shortLabel to (e.num() ?: 0.0)
            }
            .sortedBy { it.first }

        val rawName = (stateEnt?.name ?: cpuEnt?.name ?: uptimeEnt?.name ?: restartEnt?.name ?: updateEnt?.name ?: prettifySlug(slug))
            .replace(NODE_NAME_SUFFIX_REGEX, "")
            .trim()
            .ifBlank { prettifySlug(slug) }

        val kind = classifyKind(slug, rawName)
        val stateText = stateEnt?.takeIf { it.available }?.state ?: if (cpuEnt?.available == true || uptimeEnt?.available == true) "connected" else "unknown"
        val online = stateText.lowercase() in ONLINE_NODE_STATES ||
            (stateEnt == null && (cpuEnt?.available == true || uptimeEnt?.available == true))

        return NetworkNode(
            slug = slug,
            name = rawName,
            kind = kind,
            stateText = stateText,
            online = online,
            mac = trackerEnt?.str("mac")?.takeIf { it.isNotBlank() },
            ip = trackerEnt?.str("ip")?.takeIf { it.isNotBlank() },
            cpuPct = cpuEnt?.num(),
            memPct = memEnt?.num(),
            uptimeIso = uptimeEnt?.takeIf { it.available }?.state,
            uplinkMac = uplinkEnt?.takeIf { it.available }?.state,
            parentSlug = null,
            clientCount = clientsEnt?.num()?.roundToInt(),
            trackedClientCount = 0,
            temperatures = temps,
            ledLight = ledEnt,
            restartButton = restartEnt,
            updateEntity = updateEnt,
        )
    }

    private fun prettifySlug(slug: String): String = slug
        .trim('_')
        .replace('_', ' ')
        .split(' ')
        .filter { it.isNotBlank() }
        .joinToString(" ") { w ->
            when {
                w.equals("udm", true) || w.equals("usw", true) || w.equals("poe", true) || w.equals("iw", true) || w.equals("wan", true) -> w.uppercase()
                else -> w.replaceFirstChar { it.uppercase() }
            }
        }
}


internal fun formatUptimeAgo(iso: String): String? = runCatching {
    val boot = Instant.parse(iso)
    val d = Duration.between(boot, Instant.now())
    if (d.isNegative) return@runCatching null
    val days = d.toDays()
    val hours = d.toHours() % 24
    val mins = d.toMinutes() % 60
    when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${mins}m"
        else -> "${mins}m"
    }
}.getOrNull()

/* ========================================================================== */
/* BANDWIDTH & THROUGHPUT UNIT CONVERSION + HA HISTORY PARSER                 */
/* ========================================================================== */

internal fun isDataRateUnit(unit: String): Boolean =
    normalizeRateToMbps(1.0, unit) != null

internal fun isDataSizeUnit(unit: String): Boolean =
    normalizeDataSizeToMb(1.0, unit) != null

/** Normalizes any Home Assistant `data_rate` unit into Megabits per second (Mbps). */
internal fun normalizeRateToMbps(value: Double, unit: String): Double? {
    if (!value.isFinite() || value < 0.0) return null
    return when (unit.trim()) {
        "bit/s", "bps", "b/s" -> value / 1_000_000.0
        "kbit/s", "kbps", "Kbps", "kb/s", "Kb/s" -> value / 1_000.0
        "Mbit/s", "Mbps", "Mb/s", "mbps", "mbit/s" -> value
        "Gbit/s", "Gbps", "Gb/s", "gbps", "gbit/s" -> value * 1_000.0
        "B/s", "Bytes/s", "bytes/s" -> value * 8.0 / 1_000_000.0
        "kB/s", "KB/s" -> value * 8.0 / 1_000.0
        "KiB/s" -> value * 8.192 / 1_000.0
        "MB/s" -> value * 8.0
        "MiB/s" -> value * 8.388608
        "GB/s" -> value * 8_000.0
        "GiB/s" -> value * 8_589.934592
        else -> null
    }
}

/** Normalizes cumulative HA `data_size` units into Megabytes (MB). */
internal fun normalizeDataSizeToMb(value: Double, unit: String): Double? {
    if (!value.isFinite() || value < 0.0) return null
    return when (unit.trim()) {
        "B", "Bytes", "bytes" -> value / 1_000_000.0
        "kB", "KB" -> value / 1_000.0
        "KiB" -> value / 1_024.0
        "MB" -> value
        "MiB" -> value * 1.048576
        "GB" -> value * 1_000.0
        "GiB" -> value * 1_073.741824
        "TB" -> value * 1_000_000.0
        "TiB" -> value * 1_099_511.627776
        else -> null
    }
}

/** Formats a throughput value in Mbps into a crisp (number, unit) pair auto-scaled to kbps / Mbps / Gbps. */
internal fun formatThroughput(mbps: Double): Pair<String, String> {
    val clean = mbps.coerceAtLeast(0.0)
    return when {
        clean >= 1000.0 -> String.format(Locale.US, "%.2f", clean / 1000.0) to "Gbps"
        clean >= 100.0 -> "${clean.roundToInt()}" to "Mbps"
        clean >= 1.0 -> String.format(Locale.US, "%.1f", clean) to "Mbps"
        clean >= 0.001 -> "${(clean * 1000.0).roundToInt()}" to "kbps"
        else -> "0" to "kbps"
    }
}

internal fun formatThroughputCompact(mbps: Double): String {
    val (v, u) = formatThroughput(mbps)
    return "$v $u"
}

internal fun formatTransferVolumeGb(gb: Double): String {
    val clean = gb.coerceAtLeast(0.0)
    return when {
        clean >= 1000.0 -> String.format(Locale.US, "%.2f TB", clean / 1000.0)
        clean >= 10.0 -> String.format(Locale.US, "%.1f GB", clean)
        clean >= 1.0 -> String.format(Locale.US, "%.2f GB", clean)
        else -> "${(clean * 1024.0).roundToInt()} MB"
    }
}

internal fun formatLinkSpeed(mbps: Int): String = when {
    mbps >= 1000 && mbps % 1000 == 0 -> "${mbps / 1000} Gbps"
    mbps >= 1000 -> String.format(Locale.US, "%.1f Gbps", mbps / 1000.0)
    else -> "$mbps Mbps"
}

/**
 * Converts Home Assistant `history/history_during_period` payloads for download & upload sensors
 * into a time-aligned sequence of [ThroughputSample] points (Mbps).
 */
internal fun parseThroughputHistory(
    downRaw: List<JsonObject>,
    upRaw: List<JsonObject>,
    downUnit: String,
    upUnit: String,
    maxPoints: Int = 44,
): List<ThroughputSample> {
    fun extractSeries(raw: List<JsonObject>, unit: String): List<Pair<Double, Double>> {
        val pts = raw.mapNotNull { obj ->
            val s = obj["s"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
            val ts = obj["lu"]?.jsonPrimitive?.doubleOrNull
                ?: obj["lc"]?.jsonPrimitive?.doubleOrNull
                ?: return@mapNotNull null
            ts to s
        }.sortedBy { it.first }
        if (pts.isEmpty()) return emptyList()
        if (isDataRateUnit(unit) || unit.isBlank()) {
            return pts.mapNotNull { (t, v) ->
                val mbps = normalizeRateToMbps(v, unit.ifBlank { "Mbit/s" }) ?: v
                t to mbps.coerceAtLeast(0.0)
            }
        }
        // Cumulative data_size counter -> convert consecutive deltas to Mbps
        if (isDataSizeUnit(unit)) {
            val out = mutableListOf<Pair<Double, Double>>()
            for (i in 1 until pts.size) {
                val dt = pts[i].first - pts[i - 1].first
                if (dt < 1.0) continue
                val prevMb = normalizeDataSizeToMb(pts[i - 1].second, unit) ?: continue
                val curMb = normalizeDataSizeToMb(pts[i].second, unit) ?: continue
                val dMb = (curMb - prevMb).coerceAtLeast(0.0)
                val mbps = (dMb * 8.0) / dt
                out += pts[i].first to mbps
            }
            return out
        }
        return emptyList()
    }

    val downSeries = extractSeries(downRaw, downUnit)
    val upSeries = extractSeries(upRaw, upUnit)
    if (downSeries.isEmpty() && upSeries.isEmpty()) return emptyList()

    val minT = listOfNotNull(downSeries.firstOrNull()?.first, upSeries.firstOrNull()?.first).minOrNull() ?: return emptyList()
    val maxT = listOfNotNull(downSeries.lastOrNull()?.first, upSeries.lastOrNull()?.first).maxOrNull() ?: return emptyList()
    if (maxT <= minT) {
        return listOf(ThroughputSample(maxT, downSeries.lastOrNull()?.second ?: 0.0, upSeries.lastOrNull()?.second ?: 0.0))
    }

    fun sampleAt(series: List<Pair<Double, Double>>, t: Double): Double {
        if (series.isEmpty()) return 0.0
        var last = series.first().second
        for ((ptT, ptV) in series) {
            if (ptT <= t) last = ptV else break
        }
        return last
    }

    val count = maxPoints.coerceIn(8, 64)
    val step = (maxT - minT) / (count - 1).coerceAtLeast(1)
    return (0 until count).map { i ->
        val t = minT + i * step
        ThroughputSample(
            epochSec = t,
            downloadMbps = sampleAt(downSeries, t),
            uploadMbps = sampleAt(upSeries, t),
        )
    }
}

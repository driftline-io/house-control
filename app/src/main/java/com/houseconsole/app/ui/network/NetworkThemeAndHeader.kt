package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class NetColors(
    val dark: Boolean,
    val bg: Color,
    val stage: Color,
    val card: Color,
    val tile: Color,
    val pillTrack: Color,
    val pillActive: Color,
    val inspectorBg: Color,
    val border: Color,
    val borderStrong: Color,
    val ringLine: Color,
    val spokeLine: Color,
    val coreDisc: Color,
    val coreBorder: Color,
    val arcTrack: Color,
    val ink: Color,
    val inkSub: Color,
    val inkMuted: Color,
    val inkFaint: Color,
    val cyan: Color,
    val emerald: Color,
    val indigo: Color,
    val rose: Color,
    val magenta: Color,
    val amber: Color,
    val danger: Color,
)

internal fun netColorsOf(t: WcTokens): NetColors = if (t.dark) {
    NetColors(
        dark = true,
        bg = t.canvas,
        stage = Color(0xFF0A0E15),
        card = t.surface,
        tile = t.sunken,
        pillTrack = t.surface,
        pillActive = Color(0xFF1E2636),
        inspectorBg = Color(0xF00D121B),
        border = t.border,
        borderStrong = Color(0x2EFFFFFF),
        ringLine = Color(0x14FFFFFF),
        spokeLine = Color(0x09FFFFFF),
        coreDisc = Color(0xFF080B10),
        coreBorder = Color(0x24FFFFFF),
        arcTrack = Color(0x14FFFFFF),
        ink = t.ink,
        inkSub = t.inkMuted,
        inkMuted = Color(0xFF7B8BA3),
        inkFaint = Color(0xFF383B42),
        cyan = Color(0xFF1684C4),
        emerald = Color(0xFF34D399),
        indigo = Color(0xFF818CF8),
        rose = Color(0xFFEC6E8A),
        magenta = Color(0xFFCE4D69),
        amber = Color(0xFFDF840C),
        danger = Color(0xFFD93832),
    )
} else {
    NetColors(
        dark = false,
        bg = t.canvas,
        stage = t.surface,
        card = t.surface,
        tile = t.sunken,
        pillTrack = t.sunken,
        pillActive = t.surface,
        inspectorBg = Color(0xF7FFFFFF),
        border = t.border,
        borderStrong = Color(0x24111315),
        ringLine = Color(0x16111315),
        spokeLine = Color(0x0B111315),
        coreDisc = Color(0xFFFFFFFF),
        coreBorder = Color(0x1A111315),
        arcTrack = Color(0x16111315),
        ink = t.ink,
        inkSub = t.inkMuted,
        inkMuted = Color(0xFF63625D),
        inkFaint = Color(0xFFC5C8CE),
        cyan = Color(0xFF1272AC),
        emerald = Color(0xFF0E8256),
        indigo = Color(0xFF4F46E5),
        rose = Color(0xFFE11D48),
        magenta = Color(0xFFDB2777),
        amber = Color(0xFFC8740A),
        danger = Color(0xFFC22F29),
    )
}

internal object NetObsidian {
    val current: NetColors @Composable get() = netColorsOf(LocalWc.current)
    val Bg: Color @Composable get() = current.bg
    val Stage: Color @Composable get() = current.stage
    val Card: Color @Composable get() = current.card
    val Tile: Color @Composable get() = current.tile
    val PillTrack: Color @Composable get() = current.pillTrack
    val PillActive: Color @Composable get() = current.pillActive
    val InspectorBg: Color @Composable get() = current.inspectorBg
    val Border: Color @Composable get() = current.border
    val BorderStrong: Color @Composable get() = current.borderStrong
    val Ink: Color @Composable get() = current.ink
    val InkSub: Color @Composable get() = current.inkSub
    val InkMuted: Color @Composable get() = current.inkMuted
    val InkFaint: Color @Composable get() = current.inkFaint
    val Cyan: Color @Composable get() = current.cyan
    val Emerald: Color @Composable get() = current.emerald
    val Indigo: Color @Composable get() = current.indigo
    val Rose: Color @Composable get() = current.rose
    val Magenta: Color @Composable get() = current.magenta
    val Amber: Color @Composable get() = current.amber
    val Danger: Color @Composable get() = current.danger
}

internal enum class NetViewMode(val label: String) {
    Constellation("Constellation"),
    Infrastructure("Infrastructure"),
    Clients("Clients"),
}

internal enum class HubId(val title: String, val angleDeg: Double) {
    CORE("Gateway Core", 0.0),
    SWITCHES("Switches & PoE", -90.0),
    ACCESS_POINTS("Access Points", -20.0),
    INTERNET("Internet / WAN", 46.0),
    CLIENTS("Client Bands", 134.0),
    WIFI("Wi-Fi Networks", -160.0),
    ;

    fun accent(p: NetColors): Color = when (this) {
        CORE -> p.emerald
        SWITCHES -> p.indigo
        ACCESS_POINTS -> p.cyan
        INTERNET -> p.rose
        CLIENTS -> p.emerald
        WIFI -> p.magenta
    }
}

internal data class ConstellationLeaf(
    val id: String,
    val label: String,
    val sub: String?,
    val accent: Color,
    val online: Boolean = true,
    val nodeSlug: String? = null,
    val band: RadioBand? = null,
    val ssid: WifiSsid? = null,
)

internal data class ConstellationBranch(
    val hub: HubId,
    val metricText: String,
    val subLabel: String,
    val active: Boolean,
    val leaves: List<ConstellationLeaf>,
)

@Composable
internal fun NetCommandHeader(
    snap: NetworkSnapshot,
    gateway: NetworkNode?,
    latencyMetric: WanMetric?,
    downMetric: WanMetric?,
    viewMode: NetViewMode,
    wide: Boolean,
    redactIds: Boolean = false,
    onToggleRedactIds: ((Boolean) -> Unit)? = null,
    onSelectMode: (NetViewMode) -> Unit,
) {
    val internetOk = snap.internetOk ?: (snap.onlineNodes > 0)
    val statusColor = if (internetOk) NetObsidian.Emerald else NetObsidian.Danger
    val totalClients = maxOf(snap.onlineClients, snap.totalWifiClients)

    if (wide) {
        Row(
            Modifier.rise().fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(statusColor.copy(alpha = 0.14f))
                        .border(1.dp, statusColor.copy(alpha = 0.35f), RoundedCornerShape(9.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon("router-network", statusColor, Modifier.size(16.dp))
                }
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            gateway?.name ?: "Network Telemetry",
                            style = WcType.body.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
                            color = NetObsidian.Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(NetObsidian.Tile)
                                .border(1.dp, NetObsidian.Border, RoundedCornerShape(50))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor))
                                Text(
                                    if (internetOk) "Operational" else "Degraded",
                                    style = WcType.label.copy(fontSize = 10.sp),
                                    color = NetObsidian.InkSub,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    val tp = snap.throughput
                    val sub = listOfNotNull(
                        tp.downloadMbps?.let { "↓ ${formatThroughputCompact(it)}" } ?: downMetric?.let { "${it.value} ${it.unit}".trim() },
                        tp.uploadMbps?.let { "↑ ${formatThroughputCompact(it)}" },
                        latencyMetric?.let { "${it.value} ${it.unit}".trim() },
                        gateway?.uptimeIso?.let { formatUptimeAgo(it)?.let { u -> "Up $u" } },
                    ).joinToString("  ·  ")
                    if (sub.isNotBlank()) {
                        Text(sub, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            NetSegmentedPill(viewMode = viewMode, onSelect = onSelectMode)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onToggleRedactIds != null) {
                    HeaderActionChip(
                        dotColor = if (redactIds) NetObsidian.Amber else NetObsidian.InkMuted,
                        text = if (redactIds) "IDs Hidden" else "Hide IDs",
                        active = redactIds,
                        onClick = { onToggleRedactIds(!redactIds) },
                    )
                }
                HeaderMicroChip(dotColor = NetObsidian.Cyan, text = "${snap.onlineNodes}/${snap.nodes.size} nodes")
                HeaderMicroChip(dotColor = NetObsidian.Emerald, text = "$totalClients clients")
                if (snap.updatesPending > 0) {
                    HeaderMicroChip(dotColor = NetObsidian.Amber, text = "${snap.updatesPending} update")
                }
            }
        }
    } else {
        Column(Modifier.rise(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(statusColor))
                Spacer(Modifier.width(8.dp))
                Text(
                    gateway?.name ?: "Network",
                    style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                    color = NetObsidian.Ink,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (onToggleRedactIds != null) {
                    HeaderActionChip(
                        dotColor = if (redactIds) NetObsidian.Amber else NetObsidian.InkMuted,
                        text = if (redactIds) "Hidden" else "Hide IDs",
                        active = redactIds,
                        onClick = { onToggleRedactIds(!redactIds) },
                    )
                    Spacer(Modifier.width(6.dp))
                }
                HeaderMicroChip(dotColor = NetObsidian.Cyan, text = "${snap.onlineNodes}/${snap.nodes.size}")
                Spacer(Modifier.width(6.dp))
                HeaderMicroChip(dotColor = NetObsidian.Emerald, text = "$totalClients online")
            }
            NetSegmentedPill(viewMode = viewMode, onSelect = onSelectMode, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun HeaderActionChip(dotColor: Color, text: String, active: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) NetObsidian.Amber.copy(alpha = 0.16f) else NetObsidian.Card)
            .border(1.dp, if (active) NetObsidian.Amber.copy(alpha = 0.5f) else NetObsidian.Border, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
        Text(text, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = if (active) NetObsidian.Amber else NetObsidian.InkSub, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun NetSegmentedPill(
    viewMode: NetViewMode,
    onSelect: (NetViewMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(NetObsidian.PillTrack)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(12.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        NetViewMode.entries.forEach { m ->
            val active = m == viewMode
            val fillRow = modifier != Modifier
            Box(
                Modifier
                    .then(if (!fillRow) Modifier else Modifier.weight(1f))
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) NetObsidian.PillActive else Color.Transparent)
                    .border(
                        width = if (active) 1.dp else 0.dp,
                        color = if (active) NetObsidian.BorderStrong else Color.Transparent,
                        shape = RoundedCornerShape(9.dp),
                    )
                    .clickable { onSelect(m) }
                    .padding(horizontal = if (fillRow) 6.dp else 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    m.label,
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (active) NetObsidian.Ink else NetObsidian.InkMuted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun HeaderMicroChip(dotColor: Color, text: String) {
    Row(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(NetObsidian.Card)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
        Text(text, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = NetObsidian.InkSub, maxLines = 1, softWrap = false)
    }
}

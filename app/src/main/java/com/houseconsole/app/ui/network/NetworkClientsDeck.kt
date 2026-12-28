package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClientsDirectoryDeck(
    snap: NetworkSnapshot,
    wide: Boolean,
    apFilter: String?,
    bandFilter: RadioBand?,
    onApFilter: (String?) -> Unit,
    onBandFilter: (RadioBand?) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var onlineOnly by remember { mutableStateOf(true) }
    var sortByBandwidth by remember { mutableStateOf(false) }

    val apNameByMac = remember(snap.nodes) {
        snap.nodes.mapNotNull { n -> n.mac?.lowercase()?.let { it to n.name } }.toMap()
    }
    val filtered = remember(snap.clients, query, onlineOnly, sortByBandwidth, apFilter, bandFilter) {
        val q = query.trim().lowercase()
        val base = snap.clients.filter { c ->
            if (onlineOnly && !c.online) return@filter false
            if (bandFilter != null && c.radioBand != bandFilter) return@filter false
            if (!apFilter.isNullOrBlank() && !c.apMac.equals(apFilter, ignoreCase = true)) return@filter false
            if (q.isNotBlank()) {
                val hay = "${c.name} ${c.ip.orEmpty()} ${c.vendor.orEmpty()} ${c.essid.orEmpty()}".lowercase()
                if (q !in hay) return@filter false
            }
            true
        }
        if (sortByBandwidth) {
            base.sortedWith(
                compareByDescending<NetworkClient> { it.combinedLiveMbps }
                    .thenByDescending { it.combinedTotalMb }
                    .thenBy { it.name.lowercase() },
            )
        } else {
            base
        }
    }

    Column(
        Modifier.rise().fillMaxSize().clip(RoundedCornerShape(20.dp)).background(NetObsidian.Card).border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (wide) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    placeholder = { Text("Search hostname, IP, vendor…", style = WcType.bodySm, color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true, textStyle = WcType.bodySm.copy(color = NetObsidian.Ink), shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NetObsidian.Cyan, unfocusedBorderColor = NetObsidian.Border, focusedContainerColor = NetObsidian.Tile, unfocusedContainerColor = NetObsidian.Tile, cursorColor = NetObsidian.Cyan),
                    modifier = Modifier.weight(1f),
                )
                ObsidianFilterChip(if (onlineOnly) "Online (${snap.onlineClients})" else "All (${snap.clients.size})", onlineOnly, NetObsidian.Emerald) { onlineOnly = !onlineOnly }
                if (snap.hasClientBandwidth) {
                    ObsidianFilterChip("Top Bandwidth", sortByBandwidth, NetObsidian.Cyan) { sortByBandwidth = !sortByBandwidth }
                }
            }
        } else {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text("Search hostname, IP, vendor…", style = WcType.bodySm, color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true, textStyle = WcType.bodySm.copy(color = NetObsidian.Ink), shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = NetObsidian.Cyan, unfocusedBorderColor = NetObsidian.Border, focusedContainerColor = NetObsidian.Tile, unfocusedContainerColor = NetObsidian.Tile, cursorColor = NetObsidian.Cyan),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!wide) {
                ObsidianFilterChip(if (onlineOnly) "Online (${snap.onlineClients})" else "All (${snap.clients.size})", onlineOnly, NetObsidian.Emerald) { onlineOnly = !onlineOnly }
                if (snap.hasClientBandwidth) {
                    ObsidianFilterChip("Top Bandwidth", sortByBandwidth, NetObsidian.Cyan) { sortByBandwidth = !sortByBandwidth }
                }
            }
            ObsidianFilterChip("All Bands", bandFilter == null && apFilter == null, NetObsidian.Cyan) {
                onBandFilter(null); onApFilter(null)
            }
            snap.bandBreakdown.forEach { (band, cnt) ->
                ObsidianFilterChip("${band.shortLabel} · $cnt", bandFilter == band, band.color) {
                    onBandFilter(if (bandFilter == band) null else band)
                }
            }
            if (!apFilter.isNullOrBlank()) {
                val apTitle = apNameByMac[apFilter.lowercase()] ?: apFilter
                ObsidianFilterChip("AP: $apTitle ×", true, NetObsidian.Cyan) { onApFilter(null) }
            }
        }

        if (filtered.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MdiIcon("devices", NetObsidian.InkMuted, Modifier.size(30.dp))
                    Text(if (snap.clients.isEmpty()) "No network clients reported" else "No clients match your filter", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = NetObsidian.Ink)
                    if (query.isNotBlank() || bandFilter != null || !apFilter.isNullOrBlank() || onlineOnly) {
                        ObsidianActionBtn("Clear filters", NetObsidian.Cyan) {
                            query = ""; onlineOnly = false; sortByBandwidth = false; onBandFilter(null); onApFilter(null)
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 8.dp + LocalBottomDockClearance.current),
            ) {
                val rows = if (wide) filtered.chunked(2) else filtered.map { listOf(it) }
                items(rows, key = { it.joinToString("_") { c -> c.entityId } }) { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { c ->
                            ObsidianClientRow(c, apNameByMac[c.apMac?.lowercase()], wide = wide, modifier = Modifier.weight(1f))
                        }
                        if (wide && pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ObsidianFilterChip(label: String, active: Boolean, accent: Color, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(9.dp)).background(if (active) accent.copy(alpha = 0.16f) else NetObsidian.Tile)
            .border(1.dp, if (active) accent.copy(alpha = 0.45f) else NetObsidian.Border, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal), color = if (active) accent else NetObsidian.InkSub, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ObsidianClientRow(c: NetworkClient, apName: String?, wide: Boolean = true, modifier: Modifier = Modifier) {
    val bandColor = c.radioBand.color
    val wifiGen = friendlyWifiGen(c.radioProto)
    val bwText = when {
        c.rxMbps != null || c.txMbps != null -> "↓ ${formatThroughputCompact(c.rxMbps ?: 0.0)} · ↑ ${formatThroughputCompact(c.txMbps ?: 0.0)}"
        c.totalRxMb != null || c.totalTxMb != null -> "↓ ${formatTransferVolumeGb((c.totalRxMb ?: 0.0) / 1024.0)} · ↑ ${formatTransferVolumeGb((c.totalTxMb ?: 0.0) / 1024.0)}"
        else -> null
    }
    val redact = LocalRedactHardwareIds.current
    val rightLine = listOfNotNull(
        com.houseconsole.core.ha.HardwareIdRedactor.maskIp(c.ip, redact).takeIf { it.isNotBlank() },
        c.linkSpeedMbps?.let { formatLinkSpeed(it) },
    ).joinToString(" · ")
    val tag = if (c.isGuest) "Guest" else c.essid ?: if (c.radioBand == RadioBand.WIRED) "Ethernet" else null
    val meta = listOfNotNull(c.radioBand.shortLabel, wifiGen, apName, c.vendor?.take(16)).joinToString(" · ")

    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(NetObsidian.Tile).border(1.dp, NetObsidian.Border, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (c.online) bandColor else NetObsidian.InkFaint))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(c.name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = if (c.online) NetObsidian.Ink else NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(meta, style = WcType.bodySm.copy(fontSize = 11.sp), color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (wide) {
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    if (bwText != null) Text(bwText, style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.Cyan, maxLines = 1, softWrap = false)
                    if (rightLine.isNotBlank()) Text(rightLine, style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkSub, maxLines = 1, softWrap = false)
                    if (!tag.isNullOrBlank()) Text(tag, style = WcType.bodySm.copy(fontSize = 10.5.sp), color = if (c.isGuest) NetObsidian.Amber else bandColor.copy(alpha = 0.85f), maxLines = 1, softWrap = false)
                }
            } else if (!tag.isNullOrBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(tag, style = WcType.bodySm.copy(fontSize = 10.5.sp), color = if (c.isGuest) NetObsidian.Amber else bandColor.copy(alpha = 0.85f), maxLines = 1, softWrap = false)
            }
        }
        if (!wide && (bwText != null || rightLine.isNotBlank())) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                if (rightLine.isNotBlank()) Text(rightLine, style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkSub, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                else Spacer(Modifier.weight(1f))
                if (bwText != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(bwText, style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.Cyan, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

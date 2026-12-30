package com.houseconsole.app.ui

import android.content.Intent
import com.houseconsole.app.core.HouseUnits
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.QrEncoder
import com.houseconsole.app.house
import com.houseconsole.core.ha.CoreMagicPassAndMemory
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Tap-to-Enter Magic Pass Issuer UI (Wave 3).
 * Creates server-enforced expiring HMAC-SHA256 capability passes with zero app install,
 * QR matrix, NFC NDEF URI preparation, and 1-tap revocation.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MagicPassIssuerSection(
    haUrl: String,
    allowedAreaIds: Set<String>,
    wifiSsid: String,
    wifiPassword: String,
    welcomeNote: String,
    summaries: List<AreaSummary>,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = remember(ctx) { runCatching { ctx.house }.getOrNull() }
    val ha = app?.ha

    var role by remember { mutableStateOf(CoreMagicPassAndMemory.MagicPassEngine.MagicPassRole.GUEST) }
    var label by remember { mutableStateOf("Weekend Guest") }
    var durationHours by remember { mutableIntStateOf(24) }
    var tempMin by remember { mutableDoubleStateOf(18.0) }
    var tempMax by remember { mutableDoubleStateOf(25.0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var issuedUrl by remember { mutableStateOf<String?>(null) }
    var activePasses by remember { mutableStateOf<List<CoreMagicPassAndMemory.MagicPassEngine.MagicPassSummary>>(emptyList()) }

    fun loadPasses() {
        val client = ha ?: return
        scope.launch {
            runCatching { client.call(CoreMagicPassAndMemory.MagicPassEngine.CMD_LIST, buildJsonObject {}) }
                .onSuccess { res ->
                    val arr = (res as? JsonObject)?.get("magic_passes") as? JsonArray ?: return@onSuccess
                    activePasses = arr.mapNotNull { el ->
                        val o = el as? JsonObject ?: return@mapNotNull null
                        val id = (o["pass_id"] as? JsonPrimitive)?.content.orEmpty()
                        if (id.isEmpty()) return@mapNotNull null
                        val revoked = (o["revoked"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() == true
                        val checkedOut = (o["checked_out"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() == true
                        if (revoked || checkedOut) return@mapNotNull null
                        CoreMagicPassAndMemory.MagicPassEngine.MagicPassSummary(
                            passId = id,
                            label = (o["label"] as? JsonPrimitive)?.content.orEmpty().ifBlank { "Pass" },
                            role = (o["role"] as? JsonPrimitive)?.content.orEmpty().ifBlank { "guest" },
                            areaIds = (o["area_ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
                            expiresAtMs = (o["expires_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
                            tempMinC = (o["temp_min_c"] as? JsonPrimitive)?.doubleOrNull ?: 18.0,
                            tempMaxC = (o["temp_max_c"] as? JsonPrimitive)?.doubleOrNull ?: 25.0,
                            asleepMarkedAtMs = (o["asleep_marked_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
                        )
                    }
                }
        }
    }

    LaunchedEffect(ha) { loadPasses() }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(t.accent.copy(alpha = 0.08f))
            .border(1.dp, t.accent.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("TAP-TO-ENTER MAGIC PASS", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = t.accent)
        Text("Zero-install local web remote enforced by Home Assistant — no account needed, blocks locks, alarms & cameras.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CoreMagicPassAndMemory.MagicPassEngine.MagicPassRole.entries.forEach { r ->
                val sel = r == role
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (sel) t.accent else t.surface)
                        .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                        .clickable {
                            role = r
                            if (label in listOf("Weekend Guest", "Babysitter", "Guest Stay")) {
                                label = when (r) {
                                    CoreMagicPassAndMemory.MagicPassEngine.MagicPassRole.SITTER -> "Babysitter"
                                    CoreMagicPassAndMemory.MagicPassEngine.MagicPassRole.STR -> "Guest Stay"
                                    else -> "Weekend Guest"
                                }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) { Text(r.label, style = WcType.label, color = if (sel) t.onAccent else t.ink) }
            }
        }

        OutlinedTextField(
            value = label,
            onValueChange = { label = it.take(48) },
            label = { Text("Pass label") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(4 to "4h", 12 to "12h", 24 to "24h", 72 to "3d", 168 to "7d").forEach { (h, lbl) ->
                val sel = durationHours == h
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (sel) t.accent else t.surface)
                        .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                        .clickable { durationHours = h }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) { Text(lbl, style = WcType.label, color = if (sel) t.onAccent else t.ink) }
            }
        }

        val unitPrefs = LocalUnitPrefs.current
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Min", style = WcType.label, color = t.inkMuted)
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(t.surface).clickable { tempMin = (tempMin - 1.0).coerceAtLeast(16.0) }.padding(horizontal = 9.dp, vertical = 4.dp)) { Text("−", color = t.ink) }
            Text(HouseUnits.formatCanonicalTempC(tempMin, unitPrefs, decimals = 0), style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(t.surface).clickable { tempMin = (tempMin + 1.0).coerceAtMost(tempMax - 1.0) }.padding(horizontal = 9.dp, vertical = 4.dp)) { Text("+", color = t.ink) }
            Spacer(Modifier.weight(1f))
            Text("Max", style = WcType.label, color = t.inkMuted)
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(t.surface).clickable { tempMax = (tempMax - 1.0).coerceAtLeast(tempMin + 1.0) }.padding(horizontal = 9.dp, vertical = 4.dp)) { Text("−", color = t.ink) }
            Text(HouseUnits.formatCanonicalTempC(tempMax, unitPrefs, decimals = 0), style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(t.surface).clickable { tempMax = (tempMax + 1.0).coerceAtMost(28.0) }.padding(horizontal = 9.dp, vertical = 4.dp)) { Text("+", color = t.ink) }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (busy) t.sunken else t.accent)
                .clickable(enabled = !busy && ha != null) {
                    val areaIds = if (allowedAreaIds.isNotEmpty()) allowedAreaIds.toList() else summaries.filter { it.lights > 0 }.map { it.area.id }
                    if (areaIds.isEmpty()) {
                        status = "Select at least one room above first."
                        return@clickable
                    }
                    busy = true
                    status = null
                    scope.launch {
                        val spec = buildJsonObject {
                            put("role", role.id)
                            put("label", label.trim().ifBlank { role.label })
                            put("duration_hours", durationHours)
                            put("temp_min_c", tempMin)
                            put("temp_max_c", tempMax)
                            put("wifi_ssid", wifiSsid)
                            put("wifi_password", wifiPassword)
                            put("welcome_note", welcomeNote)
                            put("checkout_sweep", true)
                            put("area_ids", buildJsonArray { areaIds.forEach { add(JsonPrimitive(it)) } })
                        }
                        runCatching {
                            ha!!.call(CoreMagicPassAndMemory.MagicPassEngine.CMD_ISSUE, buildJsonObject { put("spec", spec) })
                        }.onSuccess { res ->
                            val tok = ((res as? JsonObject)?.get("token") as? JsonPrimitive)?.content.orEmpty()
                            val url = if (tok.isNotEmpty() && haUrl.isNotBlank()) CoreMagicPassAndMemory.MagicPassEngine.buildPassUrl(haUrl, tok) else tok
                            issuedUrl = url
                            status = "Magic Pass ready — share QR or pass link."
                            loadPasses()
                        }.onFailure { err ->
                            status = "Could not issue pass: ${err.message ?: "House Control integration required"}"
                        }
                        busy = false
                    }
                }
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (busy) "Issuing…" else "Issue Tap-to-Enter Pass", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (busy) t.inkMuted else t.onAccent)
        }

        status?.let { Text(it, style = WcType.label, color = t.battery) }

        issuedUrl?.let { url ->
            val matrix = remember(url) { runCatching { QrEncoder.encode(url) }.getOrNull() }
            if (matrix != null) {
                Box(Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp)) {
                    Canvas(Modifier.size(136.dp)) {
                        val quiet = 2
                        val cell = size.minDimension / (matrix.size + quiet * 2)
                        for (y in 0 until matrix.size) {
                            for (x in 0 until matrix.size) {
                                if (matrix.get(x, y)) drawRect(Color(0xFF111315), Offset((x + quiet) * cell, (y + quiet) * cell), Size(cell + 0.5f, cell + 0.5f))
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(10.dp))
                        .clickable {
                            copySensitiveClip(ctx, "Magic Pass", url)
                            status = "Pass link copied."
                        }.padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("Copy Link", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.ink) }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(10.dp))
                        .clickable {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, url)
                                putExtra(Intent.EXTRA_SUBJECT, "House Control Magic Pass")
                            }
                            runCatching { ctx.startActivity(Intent.createChooser(send, "Share Magic Pass")) }
                        }.padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("Share Pass", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.accent) }
            }
        }

        if (activePasses.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text("ACTIVE PASSES (${activePasses.size})", style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
            activePasses.forEach { p ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${p.label} (${p.role})", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val note = buildString {
                            append("${p.areaIds.size} room(s) · ${p.tempMinC.toInt()}–${p.tempMaxC.toInt()}°C")
                            if (p.asleepMarkedAtMs > 0L) append(" · Kids asleep ✓")
                        }
                        Text(note, style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Revoke",
                        style = WcType.label.copy(fontWeight = FontWeight.Bold),
                        color = t.alert,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(t.alert.copy(alpha = 0.12f))
                            .clickable {
                                val client = ha ?: return@clickable
                                scope.launch {
                                    runCatching { client.call(CoreMagicPassAndMemory.MagicPassEngine.CMD_REVOKE, buildJsonObject { put("pass_id", p.passId) }) }
                                    loadPasses()
                                }
                            }.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

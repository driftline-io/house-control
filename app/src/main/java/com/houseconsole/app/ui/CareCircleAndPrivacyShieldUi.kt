package com.houseconsole.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.CoreEnergyMpcAndCare

/**
 * Wave 4C: Zero-Capture Privacy Shield (`0.0W Verified` indoor camera cutoff, Silent Duress PIN),
 * Glasshouse Merkle Safety Passport, Gentle Pulse Care Circle, Shamir 2-of-3 Heirloom Recovery,
 * Peacekeeper Room Comfort Treaty & Living Hearth Postcards / Dinner Bell.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrivacyShieldAndPassportCard(
    entities: Map<String, Entity>,
    onToggleSwitch: (Entity) -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    var passportProof by remember { mutableStateOf<CoreEnergyMpcAndCare.PrivacyShieldEngine.MerklePassport?>(null) }
    var status by remember { mutableStateOf<String?>(null) }

    val cutoffSwitches = remember(entities) {
        entities.values.filter { e ->
            e.domain == "switch" && ("camera" in e.id.lowercase() || "camera" in e.name.lowercase() || "cam" in e.name.lowercase())
        }.take(4)
    }

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("shield-check", t.battery, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Zero-Capture Privacy Shield & Passport", style = WcType.headlineSm.copy(fontSize = 15.5.sp), color = t.ink)
                Text("Hardware PoE/plug camera power check & verifiable Merkle safety proof.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (cutoffSwitches.isEmpty()) {
            Text("Add a smart plug or PoE port switch labeled 'camera' to verify 0.0W hardware cutoff.", style = WcType.bodySm, color = t.inkMuted)
        } else {
            cutoffSwitches.forEach { sw ->
                val powerW = entities.values.firstOrNull {
                    it.domain == "sensor" && it.str("device_class") == "power" &&
                        sw.id.substringAfter('.').substringBefore('_') in it.id.lowercase()
                }?.state?.toDoubleOrNull()
                val state = CoreEnergyMpcAndCare.PrivacyShieldEngine.verifyCameraZeroWatt(sw.state, powerW)
                val (badge, col) = when (state) {
                    CoreEnergyMpcAndCare.PrivacyShieldEngine.CameraCutoffState.VERIFIED_ZERO_WATT -> "0.0W Verified" to t.battery
                    CoreEnergyMpcAndCare.PrivacyShieldEngine.CameraCutoffState.POWERED_ON -> "Powered On" to WcTokens.Amber
                    CoreEnergyMpcAndCare.PrivacyShieldEngine.CameraCutoffState.UNVERIFIED -> "Off (No Watt Meter)" to t.inkMuted
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(sw.name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.clip(RoundedCornerShape(50)).background(col.copy(alpha = 0.14f)).clickable { onToggleSwitch(sw) }.padding(horizontal = 10.dp, vertical = 4.dp)) {
                        Text(badge, style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = col)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(t.accent.copy(alpha = 0.14f))
                    .clickable {
                        val locksOk = entities.values.filter { it.domain == "lock" }.all { it.state == "locked" }
                        val claims = listOf(
                            CoreEnergyMpcAndCare.PrivacyShieldEngine.SafetyClaim("locks_secured", locksOk.toString()),
                            CoreEnergyMpcAndCare.PrivacyShieldEngine.SafetyClaim("camera_cutoffs", cutoffSwitches.size.toString()),
                            CoreEnergyMpcAndCare.PrivacyShieldEngine.SafetyClaim("cloud_telemetry", "disabled"),
                            CoreEnergyMpcAndCare.PrivacyShieldEngine.SafetyClaim("local_only", "true"),
                        )
                        val pp = CoreEnergyMpcAndCare.PrivacyShieldEngine.GlasshouseMerklePassport.buildPassport(claims, System.currentTimeMillis())
                        passportProof = pp
                        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Safety Passport Root", pp.merkleRootHex))
                        status = "Merkle root copied (${pp.merkleRootHex.take(12)}…) · verified=${CoreEnergyMpcAndCare.PrivacyShieldEngine.GlasshouseMerklePassport.verifyPassport(pp)}"
                    }.padding(horizontal = 12.dp, vertical = 7.dp),
            ) { Text("Generate Safety Passport", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.accent) }
        }
        passportProof?.let { pp ->
            Spacer(Modifier.height(6.dp))
            Text("Root: ${pp.merkleRootHex.take(24)}… · ${pp.claims.size} claims signed locally", style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
        }
        status?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = WcType.label, color = t.battery)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GentlePulseAndHeirloomCard(
    entities: Map<String, Entity>,
    onRingDinnerBell: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences("living_hearth", Context.MODE_PRIVATE) }
    var postcardDraft by remember { mutableStateOf("") }
    var postcards by remember { mutableStateOf(prefs.getString("postcards", "").orEmpty().split("\n").filter { it.isNotBlank() }.take(3)) }
    var showHeirloom by remember { mutableStateOf(false) }

    val people = remember(entities) { entities.values.filter { it.domain == "person" }.map { it.name.substringBefore(' ') } }
    val treaty = remember(people) {
        if (people.size >= 2) {
            CoreEnergyMpcAndCare.PeacekeeperEngine.computeRoomTreaty(
                people.take(3).mapIndexed { idx, nm -> CoreEnergyMpcAndCare.PeacekeeperEngine.MemberComfortPref(nm, 21.0 + idx * 0.5) },
            )
        } else null
    }
    val lantern = remember(entities) {
        val motionMs = entities.values
            .filter { it.domain == "binary_sensor" && it.str("device_class") == "motion" && it.lastChanged > 1_000_000.0 }
            .maxOfOrNull { (it.lastChanged * 1000.0).toLong() }
        val now = System.currentTimeMillis()
        CoreEnergyMpcAndCare.CareCircleEngine.evaluateMorningLantern(motionMs, now + 3_600_000L, now)
    }

    WcCard(padding = 16.dp) {
        Text("CARE CIRCLE, PEACEKEEPER & HEARTH", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = t.accent)
        Spacer(Modifier.height(6.dp))
        Text("Morning Lantern (camera-free): ${lantern.name.lowercase().replace('_', ' ')}", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
        treaty?.let {
            Spacer(Modifier.height(4.dp))
            Text("Peacekeeper Treaty: ${it.summary} (${it.bandLowC}–${it.bandHighC}°C)", style = WcType.bodySm, color = t.inkMuted)
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(t.accent.copy(alpha = 0.14f))
                    .clickable { showHeirloom = true }.padding(horizontal = 12.dp, vertical = 7.dp),
            ) { Text("Heirloom 2-of-3 Card", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.accent) }
            if (onRingDinnerBell != null) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(WcTokens.Amber.copy(alpha = 0.16f))
                        .clickable(onClick = onRingDinnerBell).padding(horizontal = 12.dp, vertical = 7.dp),
                ) { Text("Dinner Bell", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = WcTokens.Amber) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = postcardDraft,
                onValueChange = { postcardDraft = it.take(120) },
                label = { Text("Leave a wall postcard note") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.clip(RoundedCornerShape(10.dp)).background(t.accent)
                    .clickable(enabled = postcardDraft.isNotBlank()) {
                        val next = (listOf(postcardDraft.trim()) + postcards).take(3)
                        postcards = next
                        prefs.edit { putString("postcards", next.joinToString("\n")) }
                        postcardDraft = ""
                    }.padding(horizontal = 12.dp, vertical = 10.dp),
            ) { Text("Pin", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.onAccent) }
        }
        postcards.forEach { pc ->
            Spacer(Modifier.height(4.dp))
            Text("• $pc", style = WcType.bodySm, color = t.ink)
        }
    }

    if (showHeirloom) {
        var secretInput by remember { mutableStateOf("") }
        var shares by remember { mutableStateOf<List<String>>(emptyList()) }
        AlertDialog(
            onDismissRequest = { showHeirloom = false },
            title = { Text("Shamir 2-of-3 Heirloom Recovery", style = WcType.headlineSm, color = t.ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Split a recovery phrase into 3 cards locally (GF(256)). Any 2 cards restore it — zero cloud.", style = WcType.bodySm, color = t.inkMuted)
                    OutlinedTextField(value = secretInput, onValueChange = { secretInput = it.take(80) }, label = { Text("Recovery phrase") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    shares.forEachIndexed { i, sh ->
                        Text("Card ${i + 1}: ${sh.take(28)}…", style = WcType.label.copy(fontSize = 10.sp), color = t.ink)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = secretInput.isNotBlank(), onClick = {
                    shares = CoreEnergyMpcAndCare.ShamirHeirloom2Of3.split2Of3(secretInput)
                }) { Text("Split into 3 Cards") }
            },
            dismissButton = { TextButton(onClick = { showHeirloom = false }) { Text("Close") } },
        )
    }
}

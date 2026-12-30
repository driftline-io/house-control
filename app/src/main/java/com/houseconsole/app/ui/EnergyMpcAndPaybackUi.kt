package com.houseconsole.app.ui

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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EnergyNow
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.house
import com.houseconsole.core.ha.CoreEnergyMpcAndCare
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * Wave 4B: Overview Weekly Payback Receipt, 48-Step Energy MPC Planner & Snap-Your-Bill Local Tariff Parser.
 * Zero subscriptions — runs 100% locally or on your Home Assistant Brain.
 */
@Composable
fun WeeklyPaybackReceiptCard(
    entities: Map<String, Entity>,
    appConfig: AppConfig,
    onOpenEnergy: () -> Unit,
) {
    val t = LocalWc.current
    val now = remember(entities, appConfig) { EnergyNow(entities, appConfig) }
    val solarKw = now.solarKw ?: return
    val gridKw = now.importKw ?: 0.0
    val selfConsumedPct = if (solarKw > 0.05) {
        val load = (solarKw + gridKw).coerceAtLeast(0.1)
        ((solarKw.coerceAtMost(load) / load) * 100.0).toInt().coerceIn(0, 100)
    } else 0
    val cur = appConfig.entities.tariff.currencySymbol
    val estWeeklySaved = remember(now.dSolar, appConfig.entities.tariff) {
        val dailySolar = now.dSolar ?: (solarKw * 3.5)
        (dailySolar * 7.0 * appConfig.entities.tariff.peakRate * 0.45).coerceAtLeast(0.0)
    }
    WcCard(padding = 14.dp, onClick = onOpenEnergy) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("solar-power", t.solar, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("WEEKLY SOLAR PAYBACK", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = t.solar)
                Text(
                    "Est. $cur${"%.2f".format(estWeeklySaved)} saved this week · $selfConsumedPct% solar self-use",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                )
            }
            Text("MPC →", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.accent)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EnergyMpcPlannerCard(
    appConfig: AppConfig,
    entities: Map<String, Entity> = emptyMap(),
    fuseLimitW: Double = 0.0,
    onSaveTariff: ((com.houseconsole.app.core.TariffConfig) -> Unit)? = null,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ha = remember(ctx) { runCatching { ctx.house.ha }.getOrNull() }
    val energyNow = remember(entities, appConfig) { EnergyNow(entities, appConfig) }
    val hasLiveSolar = energyNow.solarKw != null || energyNow.dSolar != null
    val hasEv = remember(appConfig, entities) { com.houseconsole.app.core.EntityResolver.activeVehicles(appConfig, entities).isNotEmpty() }
    val effectiveFuseW = fuseLimitW.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    var showBillDialog by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<String?>(null) }
    var parsedBadge by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("chart-line", t.accent, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("48-Step Energy MPC & Bill Parser", style = WcType.headlineSm.copy(fontSize = 15.5.sp), color = t.ink)
                Text(
                    if (hasLiveSolar) "Co-optimizes HVAC thermal mass, battery, EV & fuse limit locally."
                    else "Connect solar or tariff sensors to compute a measured schedule.",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = t.inkMuted,
                )
            }
            if (!hasLiveSolar) {
                Box(Modifier.clip(RoundedCornerShape(50)).background(WcTokens.Amber.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 3.dp)) {
                    Text("Estimated", style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold), color = WcTokens.Amber)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(t.accent)
                    .clickable(enabled = !busy) {
                        busy = true
                        val tariff = appConfig.entities.tariff
                        val rates = List(48) { s -> if (s in 30..41) tariff.peakRate else tariff.offPeakRate }
                        val livePvKw = (energyNow.solarKw ?: 0.0).coerceAtLeast(0.0)
                        val solar = List(48) { s ->
                            if (hasLiveSolar && s in 14..36) {
                                val bell = kotlin.math.sin(((s - 14).toDouble() / 22.0) * kotlin.math.PI)
                                val basePeak = (energyNow.dSolar?.div(5.0) ?: livePvKw).coerceAtLeast(0.0)
                                (basePeak * bell).coerceAtLeast(0.0)
                            } else 0.0
                        }
                        val evTargetKwh = if (hasEv) 12.0 else 0.0
                        val client = ha
                        scope.launch {
                            val remote = if (client != null && hasLiveSolar) {
                                runCatching {
                                    client.call(
                                        "house_control/run_energy_mpc",
                                        buildJsonObject {
                                            put("config", buildJsonObject {
                                                put("tariff_by_slot", buildJsonArray { rates.forEach { add(JsonPrimitive(it)) } })
                                                put("solar_kw_by_slot", buildJsonArray { solar.forEach { add(JsonPrimitive(it)) } })
                                                if (effectiveFuseW > 0.0) put("fuse_limit_w", effectiveFuseW)
                                                put("ev_target_kwh", evTargetKwh)
                                            })
                                        },
                                    )
                                }.getOrNull() as? JsonObject
                            } else null
                            if (remote != null) {
                                val saved = (remote["projected_savings"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
                                val clipped = (remote["peak_clipped_w"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
                                summary = "24h plan ready (estimated): ${tariff.currencySymbol}${"%.2f".format(saved)} saved · peak clipped ${clipped.toInt()} W"
                            } else if (!hasLiveSolar) {
                                summary = "Connect solar/tariff sensors to compute a measured schedule."
                            } else {
                                val local = CoreEnergyMpcAndCare.EnergyMpcEngine.planSimple48StepMpc(rates, solar)
                                val chargeSlots = local.count { it.recommendedMode == "solar_charge" }
                                val peakDis = local.count { it.recommendedMode == "peak_discharge" }
                                summary = "Local 48-step estimate: $chargeSlots solar-charge slots · $peakDis peak-shave slots"
                            }
                            busy = false
                        }
                    }.padding(horizontal = 14.dp, vertical = 8.dp),
            ) { Text(if (busy) "Planning…" else "Run 24h MPC", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.onAccent) }

            Box(
                Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50))
                    .clickable { showBillDialog = true }.padding(horizontal = 14.dp, vertical = 8.dp),
            ) { Text("Snap / Paste Bill", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink) }
        }
        summary?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.battery)
        }
        parsedBadge?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = WcType.label, color = t.accent)
        }
    }

    if (showBillDialog) {
        SnapYourBillTariffDialog(
            currencySymbol = appConfig.entities.tariff.currencySymbol,
            canApply = onSaveTariff != null,
            onParsed = { parsed ->
                val cur = appConfig.entities.tariff
                val updated = cur.copy(
                    peakRate = parsed.peakRate ?: cur.peakRate,
                    offPeakRate = parsed.offPeakRate ?: cur.offPeakRate,
                    feedInRate = parsed.exportRate ?: cur.feedInRate,
                    dailySupply = parsed.dailySupply ?: cur.dailySupply,
                    useTou = if (parsed.peakRate != null && parsed.offPeakRate != null) true else cur.useTou,
                )
                onSaveTariff?.invoke(updated)
                parsedBadge = (if (onSaveTariff != null) "Saved " else "Detected ") + "${parsed.matchedFields} rate(s): " + listOfNotNull(
                    parsed.peakRate?.let { "Peak ${cur.currencySymbol}$it" },
                    parsed.offPeakRate?.let { "Off-peak ${cur.currencySymbol}$it" },
                    parsed.exportRate?.let { "Export ${cur.currencySymbol}$it" },
                    parsed.dailySupply?.let { "Supply ${cur.currencySymbol}$it" },
                ).joinToString(" · ")
                showBillDialog = false
            },
            onDismiss = { showBillDialog = false },
        )
    }
}

@Composable
private fun SnapYourBillTariffDialog(
    currencySymbol: String,
    canApply: Boolean = false,
    onParsed: (CoreEnergyMpcAndCare.EnergyMpcEngine.ParsedBillTariff) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    var rawText by remember { mutableStateOf("") }
    val preview = remember(rawText) { CoreEnergyMpcAndCare.EnergyMpcEngine.parseBillTextToTariff(rawText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste Utility Bill Tariff", style = WcType.headlineSm, color = t.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Parsed 100% locally on your device. Example: Peak $0.42/kWh, Off-Peak $0.18/kWh, Feed-in $0.07/kWh, Supply $1.10/day.", style = WcType.bodySm, color = t.inkMuted)
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it.take(1500) },
                    label = { Text("Bill text") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (preview.matchedFields > 0) {
                    Text(
                        "Found: peak=${preview.peakRate?.let { "$currencySymbol$it" } ?: "—"} · off-peak=${preview.offPeakRate?.let { "$currencySymbol$it" } ?: "—"} · export=${preview.exportRate?.let { "$currencySymbol$it" } ?: "—"}",
                        style = WcType.label,
                        color = t.battery,
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = preview.matchedFields > 0, onClick = { onParsed(preview) }) { Text(if (canApply) "Apply Rates" else "Use Rates") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

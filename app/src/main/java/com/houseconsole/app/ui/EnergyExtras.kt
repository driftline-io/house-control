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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material.icons.filled.Paid
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.PowerBreakdown
import com.houseconsole.app.core.PowerCategory
import com.houseconsole.app.core.PowerConsumer
import com.houseconsole.app.core.PowerSource
import com.houseconsole.app.core.TariffCalculator
import com.houseconsole.app.core.TariffConfig
import com.houseconsole.app.core.TariffWindow
import com.houseconsole.app.ha.Entity
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

private val COL_EMERALD: Color @Composable get() = LocalWc.current.battery
private val COL_AMBER: Color @Composable get() = LocalWc.current.solar
private val COL_BLUE: Color @Composable get() = LocalWc.current.house
private val COL_ROSE: Color @Composable get() = LocalWc.current.alert

/* -------------------------------------------------------------------------- */
/* 1.1 ELECTRICITY COST & TARIFF TRACKER CARD                                 */
/* -------------------------------------------------------------------------- */

@Composable
internal fun CostTariffCard(
    x: EnergyNow,
    hourlySlices: List<com.houseconsole.app.core.HourlyEnergySlice> = emptyList(),
    tariff: TariffConfig,
    onSaveTariff: (TariffConfig) -> Unit,
) {
    val t = LocalWc.current
    var editing by remember { mutableStateOf(false) }
    val hour = Instant.ofEpochMilli(clockMinute()).atZone(LocalHomeZone.current).hour
    val period = remember(tariff, hour) { TariffCalculator.currentPeriod(tariff, hour) }
    val exportPeriod = remember(tariff, hour) { TariffCalculator.currentExportPeriod(tariff, hour) }
    val sym = tariff.currencySymbol.ifBlank { "$" }

    val importKwh = x.dImport ?: 0.0
    val exportKwh = x.dExport ?: 0.0
    val pvKwh = x.dSolar ?: 0.0
    val netToday = remember(hourlySlices, importKwh, exportKwh, tariff) {
        if (hourlySlices.isNotEmpty()) TariffCalculator.dailyNetCostHourly(hourlySlices, tariff)
        else TariffCalculator.dailyNetCost(importKwh, exportKwh, tariff)
    }
    val savingsToday = remember(hourlySlices, pvKwh, exportKwh, tariff) {
        if (hourlySlices.isNotEmpty()) TariffCalculator.solarSavingsHourly(hourlySlices, tariff)
        else TariffCalculator.solarSavingsToday(pvKwh, exportKwh, tariff)
    }
    val (adviceText, adviceGood) = remember(x.solarKw, x.loadKw, x.soc, tariff, hour) {
        TariffCalculator.runAdvice(x.solarKw, x.loadKw, x.soc, tariff, hour)
    }
    val periodColor = when {
        period.isPeak -> COL_ROSE
        period.isOffPeak -> COL_EMERALD
        else -> COL_BLUE
    }

    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Paid, null, tint = COL_EMERALD, modifier = Modifier.size(21.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "Cost & tariff",
                style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold),
                color = t.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(periodColor.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${period.label} · ${TariffCalculator.formatCents(period.ratePerKwh, sym)}/kWh",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    color = periodColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(t.sunken).clickable { editing = true },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Edit, "Edit tariff", tint = t.inkMuted, modifier = Modifier.size(15.dp)) }
        }

        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 11.dp),
            ) {
                Text(if (netToday <= 0.0) "Today's credit" else "Today's bill", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                Spacer(Modifier.height(4.dp))
                val netColor = if (netToday <= 0.0) COL_EMERALD else t.ink
                Text(
                    TariffCalculator.formatMoney(netToday, sym),
                    style = WcType.headlineMd.copy(fontWeight = FontWeight.Bold, fontSize = 22.sp),
                    color = netColor,
                )
                Text(
                    if (netToday <= 0.0) "In credit today" else "Incl. ${TariffCalculator.formatMoney(tariff.dailySupply, sym)} supply",
                    style = WcType.bodySm.copy(fontSize = 11.sp),
                    color = t.inkDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 11.dp),
            ) {
                Text("Solar saved", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                Spacer(Modifier.height(4.dp))
                Text(
                    TariffCalculator.formatMoney(savingsToday, sym),
                    style = WcType.headlineMd.copy(fontWeight = FontWeight.Bold, fontSize = 22.sp),
                    color = COL_EMERALD,
                )
                Text(
                    "Export ${TariffCalculator.formatCents(exportPeriod.ratePerKwh, sym)}/kWh",
                    style = WcType.bodySm.copy(fontSize = 11.sp),
                    color = t.inkDim,
                    maxLines = 1,
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        val adviceColor = if (adviceGood) COL_EMERALD else if (period.isPeak) COL_AMBER else t.inkMuted
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(adviceColor.copy(alpha = if (adviceGood || period.isPeak) 0.12f else 0.08f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(adviceColor))
            Spacer(Modifier.width(8.dp))
            Text(adviceText, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (adviceGood || period.isPeak) adviceColor else t.inkMuted)
        }
    }

    if (editing) {
        TariffConfigDialog(
            initial = tariff,
            onSave = { onSaveTariff(it); editing = false },
            onClose = { editing = false },
        )
    }
}

private fun fmtRate(v: Double): String = "%.4f".format(v).trimEnd('0').let { if (it.endsWith('.')) "${it}0" else it }

@Composable
private fun TariffConfigDialog(
    initial: TariffConfig,
    onSave: (TariffConfig) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var activeTab by remember { mutableStateOf(0) } // 0 = Import, 1 = Export
    var flat by remember(initial) { mutableStateOf(fmtRate(initial.flatRate)) }
    var fit by remember(initial) { mutableStateOf(fmtRate(initial.feedInRate)) }
    var supply by remember(initial) { mutableStateOf(fmtRate(initial.dailySupply)) }
    var currency by remember(initial) { mutableStateOf(initial.currencySymbol.ifBlank { "$" }) }
    var importRows by remember(initial) {
        mutableStateOf(
            if (initial.importWindows.isNotEmpty()) initial.importWindows
            else if (initial.useTou) TariffCalculator.defaultImportWindows(initial)
            else emptyList(),
        )
    }
    var exportRows by remember(initial) { mutableStateOf(initial.exportWindows) }
    var presetRevision by remember(initial) { androidx.compose.runtime.mutableIntStateOf(0) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 500.dp)
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Electricity tariffs", style = WcType.headlineSm, color = t.ink)
                        Text("Set start/end hours & $/kWh for import and export", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }

                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("Import (${importRows.size})" to 0, "Export (${exportRows.size})" to 1).forEach { (label, idx) ->
                        val sel = activeTab == idx
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) t.accent else Color.Transparent)
                                .clickable { activeTab = idx }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (sel) Color.White else t.inkMuted)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    @OptIn(ExperimentalLayoutApi::class)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("CURRENCY & QUICK PRESETS", style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("$", "A$", "£", "€", "NZ$", "C$").forEach { symOpt ->
                                val sel = currency == symOpt
                                Box(
                                    Modifier.clip(RoundedCornerShape(50))
                                        .background(if (sel) t.accent else t.sunken)
                                        .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                        .clickable { currency = symOpt }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) { Text(symOpt, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = if (sel) Color.White else t.ink) }
                            }
                            com.houseconsole.app.core.TariffPresets.ALL.forEach { preset ->
                                Box(
                                    Modifier.clip(RoundedCornerShape(50))
                                        .background(t.accent.copy(alpha = 0.14f))
                                        .border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(50))
                                        .clickable {
                                            currency = preset.currencySymbol
                                            flat = fmtRate(preset.flatRate)
                                            fit = fmtRate(preset.feedInRate)
                                            supply = fmtRate(preset.dailySupply)
                                            importRows = preset.importWindows
                                            exportRows = preset.exportWindows
                                            presetRevision++
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) { Text(preset.label, style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.accent) }
                            }
                        }
                    }
                    if (activeTab == 0) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = flat,
                                onValueChange = { flat = it },
                                label = { Text("Default ($/kWh)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                textStyle = WcType.bodySm,
                            )
                            OutlinedTextField(
                                value = supply,
                                onValueChange = { supply = it },
                                label = { Text("Supply ($/day)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                textStyle = WcType.bodySm,
                            )
                        }
                        TariffWindowListEditor(
                            title = "Import time windows",
                            emptyHint = "Using default import rate all day. Add windows for Peak, Off-Peak, or Free EV hours.",
                            windows = importRows,
                            presetRevision = presetRevision,
                            defaultLabel = "Peak",
                            defaultRate = 0.45,
                            onChange = { importRows = it },
                        )
                    } else {
                        OutlinedTextField(
                            value = fit,
                            onValueChange = { fit = it },
                            label = { Text("Default FiT ($/kWh)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = WcType.bodySm,
                        )
                        TariffWindowListEditor(
                            title = "Export time windows",
                            emptyHint = "Using default feed-in rate all day. Add windows for evening bonus or solar sponge feed-in tariffs.",
                            windows = exportRows,
                            presetRevision = presetRevision,
                            defaultLabel = "Evening FiT",
                            defaultRate = 0.12,
                            onChange = { exportRows = it },
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("Cancel") }
                    TextButton(onClick = {
                        onSave(
                            initial.copy(
                                useTou = importRows.isNotEmpty(),
                                currencySymbol = currency,
                                flatRate = flat.toDoubleOrNull()?.coerceIn(0.0, 10.0) ?: initial.flatRate,
                                feedInRate = fit.toDoubleOrNull()?.coerceIn(-2.0, 10.0) ?: initial.feedInRate,
                                dailySupply = supply.toDoubleOrNull()?.coerceIn(0.0, 20.0) ?: initial.dailySupply,
                                importWindows = importRows,
                                exportWindows = exportRows,
                            ),
                        )
                    }) { Text("Save") }
                }
            }
        }
    }
}

@Composable
private fun TariffWindowListEditor(
    title: String,
    emptyHint: String,
    windows: List<TariffWindow>,
    presetRevision: Int,
    defaultLabel: String,
    defaultRate: Double,
    onChange: (List<TariffWindow>) -> Unit,
) {
    val t = LocalWc.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(t.accent.copy(alpha = 0.14f))
                .clickable {
                    val nextStart = windows.lastOrNull()?.endHour?.let { it % 24 } ?: 14
                    val nextEnd = ((nextStart + 6) % 24).let { if (it == 0) 24 else it }
                    onChange(windows + TariffWindow(defaultLabel, nextStart, nextEnd, defaultRate))
                }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Add, "Add window", tint = t.accent, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text("Add window", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
        }
    }

    if (windows.isEmpty()) {
        Text(emptyHint, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkDim)
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            windows.forEachIndexed { idx, w ->
                var labelText by remember(idx, windows.size, presetRevision) { mutableStateOf(w.label) }
                var startText by remember(idx, windows.size, presetRevision) { mutableStateOf(w.startHour.toString()) }
                var endText by remember(idx, windows.size, presetRevision) { mutableStateOf(w.endHour.toString()) }
                var rateText by remember(idx, windows.size, presetRevision) { mutableStateOf(fmtRate(w.ratePerKwh)) }

                fun emit(l: String = labelText, s: String = startText, e: String = endText, r: String = rateText) {
                    val next = windows.toMutableList()
                    next[idx] = w.copy(
                        label = l,
                        startHour = s.toIntOrNull()?.coerceIn(0, 23) ?: w.startHour,
                        endHour = e.toIntOrNull()?.coerceIn(0, 24) ?: w.endHour,
                        ratePerKwh = r.toDoubleOrNull()?.coerceIn(-2.0, 10.0) ?: w.ratePerKwh,
                    )
                    onChange(next)
                }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.sunken)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = labelText,
                            onValueChange = { labelText = it; emit(l = it) },
                            label = { Text("Name") },
                            singleLine = true,
                            textStyle = WcType.bodySm,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(t.alert.copy(alpha = 0.12f))
                                .clickable { onChange(windows.toMutableList().also { it.removeAt(idx) }) },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.DeleteOutline, "Remove", tint = t.alert, modifier = Modifier.size(18.dp)) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = startText,
                            onValueChange = {
                                val clean = it.filter(Char::isDigit).take(2)
                                startText = clean
                                emit(s = clean)
                            },
                            label = { Text("Start hr", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            textStyle = WcType.bodySm,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = endText,
                            onValueChange = {
                                val clean = it.filter(Char::isDigit).take(2)
                                endText = clean
                                emit(e = clean)
                            },
                            label = { Text("End hr", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            textStyle = WcType.bodySm,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = rateText,
                            onValueChange = {
                                rateText = it
                                emit(r = it)
                            },
                            label = { Text("$/kWh", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            textStyle = WcType.bodySm,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 1.2 LIVE POWER BREAKDOWN + WATTAGE CALIBRATION + 24H HISTORY               */
/* -------------------------------------------------------------------------- */

@Composable
internal fun PowerBreakdownCard(
    config: AppConfig,
    entities: Map<String, Entity>,
    totalHouseKw: Double?,
    onOpenHistory: ((Entity) -> Unit)? = null,
    onSaveEntityConfig: (EntityConfig) -> Unit,
) {
    val t = LocalWc.current
    val totalHouseW = totalHouseKw?.takeIf { it > 0.0 }?.times(1000.0)
    val breakdown = remember(entities, config, totalHouseW) {
        PowerBreakdown.compute(config, entities, totalHouseW)
    }
    val tariff = config.entities.tariff
    val hour = Instant.ofEpochMilli(clockMinute()).atZone(LocalHomeZone.current).hour
    val ratePerKwh = remember(tariff, hour) { TariffCalculator.currentPeriod(tariff, hour).ratePerKwh }
    val sym = tariff.currencySymbol.ifBlank { "$" }

    var filter by remember { mutableStateOf(0) } // 0 = All, 1 = Measured, 2 = Estimated
    var expandedKeys by remember { mutableStateOf(emptySet<String>()) }
    var showAll by remember { mutableStateOf(false) }
    var calibrating by remember { mutableStateOf<PowerConsumer?>(null) }
    var showDepsDialog by remember { mutableStateOf(false) }

    val filtered = remember(breakdown.consumers, filter) {
        when (filter) {
            1 -> breakdown.consumers.filter { it.source == PowerSource.Measured }
            2 -> breakdown.consumers.filter { it.source == PowerSource.Estimated }
            else -> breakdown.consumers
        }
    }
    val visible = if (showAll) filtered else filtered.take(7)
    val denom = breakdown.denominatorWatts

    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.ElectricalServices, null, tint = COL_BLUE, modifier = Modifier.size(21.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "Live power breakdown",
                style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold),
                color = t.ink,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val badgeText = breakdown.accountedPct?.let { "$it% tracked" }
                ?: "${breakdown.consumers.size} active"
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(COL_BLUE.copy(alpha = if (t.dark) 0.18f else 0.13f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(badgeText, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = COL_BLUE, maxLines = 1, softWrap = false)
            }
        }

        Spacer(Modifier.height(14.dp))
        val mFrac = (breakdown.measuredWatts / denom).toFloat().coerceIn(0f, 1f)
        val eFrac = (breakdown.estimatedWatts / denom).toFloat().coerceIn(0f, 1f)
        val uFrac = (breakdown.untrackedWatts / denom).toFloat().coerceIn(0f, 1f)
        Row(
            Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)).background(t.sunken),
        ) {
            if (mFrac > 0.005f) Box(Modifier.fillMaxHeight().weight(mFrac).background(COL_EMERALD))
            if (eFrac > 0.005f) Box(Modifier.fillMaxHeight().weight(eFrac).background(COL_AMBER))
            if (uFrac > 0.005f) Box(Modifier.fillMaxHeight().weight(uFrac).background(t.inkDim.copy(alpha = 0.25f)))
        }

        Spacer(Modifier.height(8.dp))
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BreakdownLegendDot(COL_EMERALD, "Measured ${powerText(breakdown.measuredWatts / 1000.0)}")
            BreakdownLegendDot(COL_AMBER, "Est. ${powerText(breakdown.estimatedWatts / 1000.0)}")
            if (totalHouseW != null) {
                BreakdownLegendDot(t.inkDim.copy(alpha = 0.45f), "Other ${powerText(breakdown.untrackedWatts / 1000.0)}")
            }
        }

        Spacer(Modifier.height(12.dp))
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val pills = listOf(
                0 to "All (${breakdown.consumers.size})",
                1 to "Measured (${breakdown.consumers.count { it.source == PowerSource.Measured }})",
                2 to "Estimated (${breakdown.consumers.count { it.source == PowerSource.Estimated }})",
            )
            pills.forEach { (idx, label) ->
                val active = filter == idx
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (active) t.accent else t.sunken)
                        .clickable { filter = idx }
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                ) {
                    Text(
                        label,
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (active) Color.White else t.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        if (visible.isEmpty()) {
            Text(
                when (filter) {
                    1 -> "No active measured power sensors right now."
                    2 -> "No active estimated devices right now."
                    else -> "No active devices detected right now."
                },
                style = WcType.bodySm,
                color = t.inkMuted,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visible.forEach { item ->
                    val expanded = item.key in expandedKeys
                    PowerConsumerRow(
                        item = item,
                        denom = denom,
                        ratePerKwh = ratePerKwh,
                        currencySymbol = sym,
                        expanded = expanded,
                        onClick = {
                            if (item.children.isNotEmpty()) {
                                expandedKeys = if (expanded) expandedKeys - item.key else expandedKeys + item.key
                            } else {
                                calibrating = item
                            }
                        },
                        onChildClick = { child -> calibrating = child },
                    )
                }
                if (filtered.size > 7) {
                    Text(
                        if (showAll) "Show less" else "Show all ${filtered.size} devices",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = t.accent,
                        modifier = Modifier.padding(top = 2.dp).clickable { showAll = !showAll },
                    )
                }
            }
        }

        if (filter == 0 && totalHouseW != null && breakdown.untrackedWatts >= 5.0) {
            Spacer(Modifier.height(10.dp))
            val pct = ((breakdown.untrackedWatts / denom) * 100.0).roundToInt().coerceIn(0, 100)
            val hrCost = TariffCalculator.costPerHour(breakdown.untrackedWatts, ratePerKwh)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.sunken.copy(alpha = 0.65f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("home-lightning-bolt-outline", t.inkMuted, Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Other / Untracked", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.inkMuted)
                    Text("Always-on & unmonitored loads (fridge, router, standby…)", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(powerText(breakdown.untrackedWatts / 1000.0), style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.inkMuted)
                    Text("${TariffCalculator.formatMoney(hrCost, sym)}/hr · $pct%", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
                }
            }
        }

        val hiddenCount = config.entities.hiddenPowerEntities.size
        val depCount = config.entities.powerDependencies.size
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (breakdown.measuredSensorCount == 0) "Tap any device to calibrate watts or add rules · add smart plugs or Powercalc for live watts"
                else "Tap any device to calibrate watts, add dependency rules, view 24h history, or hide",
                style = WcType.bodySm.copy(fontSize = 11.sp),
                color = t.inkDim,
                modifier = Modifier.weight(1f),
            )
            if (depCount > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "$depCount ${if (depCount == 1) "rule" else "rules"}",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.accent,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clickable { showDepsDialog = true },
                )
            }
            if (hiddenCount > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "Restore $hiddenCount hidden",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.accent,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clickable {
                        onSaveEntityConfig(config.entities.copy(hiddenPowerEntities = emptyList()))
                    },
                )
            }
        }
    }

    if (showDepsDialog) {
        PowerDependenciesDialog(
            dependencies = config.entities.powerDependencies,
            entities = entities,
            onRemove = { key ->
                val next = config.entities.powerDependencies.toMutableMap()
                next.remove(key)
                onSaveEntityConfig(config.entities.copy(powerDependencies = next))
                if (next.isEmpty()) showDepsDialog = false
            },
            onClose = { showDepsDialog = false },
        )
    }

    calibrating?.let { item ->
        val entity = item.entityId?.let { entities[it] }
        val currentDep = config.entities.powerDependencies[item.key]
            ?: item.entityId?.let { config.entities.powerDependencies[it] }
        PowerCalibrationDialog(
            item = item,
            entity = entity,
            entities = entities,
            currentDependencyId = currentDep,
            onOpenHistory = if (entity != null && onOpenHistory != null) {
                { calibrating = null; onOpenHistory(entity) }
            } else null,
            onSave = { watts, depId, resetDefault ->
                val targetKey = item.entityId ?: item.key
                val nextOverrides = config.entities.powerOverrides.toMutableMap()
                if (resetDefault) {
                    nextOverrides.remove(item.key)
                    item.entityId?.let { nextOverrides.remove(it) }
                } else if (watts != null) {
                    nextOverrides[targetKey] = watts
                }
                val nextDeps = config.entities.powerDependencies.toMutableMap()
                nextDeps.remove(item.key)
                item.entityId?.let { nextDeps.remove(it) }
                if (!resetDefault && !depId.isNullOrBlank()) {
                    nextDeps[targetKey] = depId
                }
                onSaveEntityConfig(
                    config.entities.copy(
                        powerOverrides = nextOverrides,
                        powerDependencies = nextDeps,
                    ),
                )
                calibrating = null
            },
            onHide = {
                val targetId = item.entityId
                if (targetId != null) {
                    val nextHidden = (config.entities.hiddenPowerEntities + targetId).distinct()
                    onSaveEntityConfig(config.entities.copy(hiddenPowerEntities = nextHidden))
                }
                calibrating = null
            },
            onClose = { calibrating = null },
        )
    }
}

@Composable
private fun BreakdownLegendDot(color: Color, text: String) = LegendDot(color, text)

@Composable
private fun PowerConsumerRow(
    item: PowerConsumer,
    denom: Double,
    ratePerKwh: Double,
    currencySymbol: String,
    expanded: Boolean,
    onClick: () -> Unit,
    onChildClick: (PowerConsumer) -> Unit,
) {
    val t = LocalWc.current
    val isMeasured = item.source == PowerSource.Measured
    val accent = if (isMeasured) COL_EMERALD else COL_AMBER
    val share = (item.watts / denom).toFloat().coerceIn(0.02f, 1f)
    val pct = ((item.watts / denom) * 100.0).roundToInt().coerceIn(0, 100)
    val hrCost = TariffCalculator.costPerHour(item.watts, ratePerKwh)
    val mdi = when (item.category) {
        PowerCategory.Ev -> "car-electric"
        PowerCategory.Climate -> "air-conditioner"
        PowerCategory.Pool -> "pool"
        PowerCategory.Appliance -> "washing-machine"
        PowerCategory.Light -> "lightbulb-on"
        PowerCategory.Media -> "television"
        PowerCategory.Fan -> "fan"
        PowerCategory.Plug -> "power-plug"
        PowerCategory.Other -> "flash"
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.sunken)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { MdiIcon(mdi, accent, Modifier.size(17.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.name,
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(accent.copy(alpha = 0.16f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(
                            when {
                                isMeasured -> "LIVE"
                                item.calibrated -> "CAL"
                                else -> "EST"
                            },
                            style = WcType.label.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                            color = accent,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                item.detail?.let {
                    Text(it, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(powerText(item.watts / 1000.0), style = WcType.bodySm.copy(fontWeight = FontWeight.Bold), color = t.ink, maxLines = 1, softWrap = false)
                Text("${TariffCalculator.formatMoney(hrCost, currencySymbol)}/hr · $pct%", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim, maxLines = 1, softWrap = false)
            }
        }
        Spacer(Modifier.height(7.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(t.border)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(share).clip(RoundedCornerShape(50)).background(accent))
        }
        if (expanded && item.children.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item.children.forEach { child ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onChildClick(child) }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            child.name,
                            style = WcType.bodySm.copy(fontSize = 12.sp),
                            color = t.inkMuted,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            powerText(child.watts / 1000.0),
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = t.ink,
                        )
                    }
                }
            }
        }
    }
}

private val DEP_CANDIDATE_DOMAINS = setOf(
    "switch", "binary_sensor", "sensor", "climate", "fan", "pump",
    "input_boolean", "media_player", "light", "water_heater", "humidifier",
)

@Composable
private fun PowerCalibrationDialog(
    item: PowerConsumer,
    entity: Entity?,
    entities: Map<String, Entity>,
    currentDependencyId: String?,
    onOpenHistory: (() -> Unit)?,
    onSave: (watts: Double?, dependencyId: String?, resetDefault: Boolean) -> Unit,
    onHide: () -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val isEstimated = item.source == PowerSource.Estimated
    val initialWattsText = remember(item.key) { item.watts.roundToInt().toString() }
    var wattsInput by remember(item.key) { mutableStateOf(initialWattsText) }
    var selectedDepId by remember(item.key, currentDependencyId) { mutableStateOf(currentDependencyId.orEmpty()) }
    var pickingDep by remember(item.key) { mutableStateOf(false) }
    var depQuery by remember(item.key) { mutableStateOf("") }

    val deviceWords = remember(item.name, item.entityId) {
        "${item.name} ${item.entityId.orEmpty()}"
            .lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in setOf("switch", "sensor", "climate", "light", "entity", "est") }
            .toSet()
    }
    val depCandidates = remember(entities, item.entityId, depQuery, deviceWords) {
        val q = depQuery.trim().lowercase()
        entities.values
            .filter { e ->
                e.domain in DEP_CANDIDATE_DOMAINS &&
                    e.id != item.entityId &&
                    (q.isEmpty() || e.name.lowercase().contains(q) || e.id.lowercase().contains(q))
            }
            .sortedWith(
                compareByDescending<Entity> { e ->
                    val hay = "${e.name.lowercase()} ${e.id.lowercase()}"
                    deviceWords.count { it in hay }
                }.thenBy { it.name.lowercase() },
            )
            .take(40)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Tune, null, tint = t.accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.name, style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        item.entityId?.let {
                            Text(it, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }

                if (isEstimated) {
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = wattsInput,
                        onValueChange = { wattsInput = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Estimated active wattage (W)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Set this to your appliance's real draw (e.g. from its label or clamp meter). Syncs across devices.",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = t.inkDim,
                    )

                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Only draws power when…",
                        style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                    )
                    Spacer(Modifier.height(6.dp))
                    val depEntity = selectedDepId.takeIf { it.isNotBlank() }?.let { entities[it] }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .border(1.dp, if (pickingDep) t.accent else t.border, RoundedCornerShape(12.dp))
                            .clickable { pickingDep = !pickingDep }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                when {
                                    selectedDepId.isBlank() -> "Always when on (no dependency)"
                                    depEntity != null -> depEntity.name
                                    else -> selectedDepId
                                },
                                style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                                color = if (selectedDepId.isBlank()) t.inkMuted else t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (selectedDepId.isNotBlank()) {
                                val stTxt = depEntity?.let { if (PowerBreakdown.isEntityActive(it)) "Currently active" else "Currently off/idle" } ?: "Not found"
                                Text(
                                    "$selectedDepId · $stTxt",
                                    style = WcType.bodySm.copy(fontSize = 11.sp),
                                    color = t.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (selectedDepId.isNotBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(t.surface)
                                    .clickable { selectedDepId = ""; pickingDep = false },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Close, "Clear dependency", tint = t.inkMuted, modifier = Modifier.size(14.dp)) }
                        } else {
                            Spacer(Modifier.width(6.dp))
                            Text(if (pickingDep) "Done" else "Choose", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
                        }
                    }

                    if (pickingDep) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = depQuery,
                            onValueChange = { depQuery = it },
                            label = { Text("Search entities (e.g. chlorinator, pump)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(t.sunken)
                                .verticalScroll(rememberScrollState())
                                .padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (depCandidates.isEmpty()) {
                                Text(
                                    "No matching entities found",
                                    style = WcType.bodySm,
                                    color = t.inkMuted,
                                    modifier = Modifier.padding(10.dp),
                                )
                            } else {
                                depCandidates.forEach { cand ->
                                    val isSel = cand.id == selectedDepId
                                    val activeNow = PowerBreakdown.isEntityActive(cand)
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isSel) t.accent.copy(alpha = 0.14f) else t.surface)
                                            .clickable {
                                                selectedDepId = cand.id
                                                pickingDep = false
                                                depQuery = ""
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                cand.name,
                                                style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                                                color = if (isSel) t.accent else t.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                cand.id,
                                                style = WcType.bodySm.copy(fontSize = 10.5.sp),
                                                color = t.inkMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            cand.state,
                                            style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                            color = if (activeNow) COL_EMERALD else t.inkDim,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 96.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "If set, this device only counts toward live power while the selected entity is active (e.g. a pool heater that needs the chlorinator or pump running).",
                        style = WcType.bodySm.copy(fontSize = 11.sp),
                        color = t.inkDim,
                    )
                }

                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onOpenHistory != null && entity != null) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(t.sunken)
                                .clickable(onClick = onOpenHistory)
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.ShowChart, null, tint = t.accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("View 24h history graph", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                        }
                    }
                    if (item.entityId != null) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(t.sunken)
                                .clickable(onClick = onHide)
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.VisibilityOff, null, tint = t.inkMuted, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("Hide from power breakdown", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.inkMuted)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    if (isEstimated && (item.calibrated || !currentDependencyId.isNullOrBlank())) {
                        TextButton(onClick = { onSave(null, null, true) }) { Text("Reset default") }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    Row {
                        TextButton(onClick = onClose) { Text("Close") }
                        if (isEstimated) {
                            TextButton(onClick = {
                                val parsedWatts = wattsInput.toDoubleOrNull()?.coerceIn(1.0, 25_000.0)
                                val wattsChanged = wattsInput != initialWattsText
                                val wattsToSave = if (wattsChanged || item.calibrated) parsedWatts else null
                                onSave(wattsToSave, selectedDepId.takeIf { it.isNotBlank() }, false)
                            }) { Text("Save") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PowerDependenciesDialog(
    dependencies: Map<String, String>,
    entities: Map<String, Entity>,
    onRemove: (String) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Tune, null, tint = t.accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Power dependency rules", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "These estimated devices only count toward live power while their required entity is active.",
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                )
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    dependencies.entries.forEach { (targetKey, depId) ->
                        val targetName = entities[targetKey]?.name ?: targetKey
                        val depEntity = entities[depId]
                        val depName = depEntity?.name ?: depId
                        val activeNow = depEntity?.let { PowerBreakdown.isEntityActive(it) } == true
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(t.sunken)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(targetName, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text(
                                    "Requires $depName · ${if (activeNow) "Active now" else "Off/idle"}",
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                    color = if (activeNow) COL_EMERALD else t.inkMuted,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(t.surface)
                                    .clickable { onRemove(targetKey) },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.DeleteOutline, "Remove rule", tint = t.inkMuted, modifier = Modifier.size(16.dp)) }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("Done") }
                }
            }
        }
    }
}

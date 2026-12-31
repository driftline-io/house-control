package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Fireplace
import androidx.compose.material.icons.filled.HeatPump
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Pool
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.core.content.edit
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.houseconsole.app.house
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun TariffClimateAdvisorCard(
    advice: com.houseconsole.app.core.ClimateIntelligence.TariffClimateAdvice,
    config: com.houseconsole.app.core.TariffClimateConfig,
    onApply: () -> Unit,
    onRevert: () -> Unit,
    modifier: Modifier = Modifier,
    onUpdateConfig: ((com.houseconsole.app.core.TariffClimateConfig) -> Unit)? = null,
) {
    val t = LocalWc.current
    val accent = when (advice.kind) {
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.PEAK_SHIFT -> WcTokens.Amber
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.SOLAR_PRECOOL,
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.SOLAR_PREHEAT,
        -> Color(0xFF119B67)
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.FREE_PRECOOL -> COOL
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.FREE_PREHEAT -> WcTokens.Amber
    }
    val icon = when (advice.kind) {
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.PEAK_SHIFT -> "lightning-bolt"
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.SOLAR_PRECOOL,
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.SOLAR_PREHEAT,
        -> "solar-power-variant"
        else -> "clock-outline"
    }
    val autoEnabled = if (advice.isPeakShift) config.autoPeakShift else config.autoPrecondition
    val autoLabel = if (advice.isPeakShift) "Auto-shift on Peak" else "Auto pre-condition"

    WcCard(modifier = modifier, padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.18f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(icon, accent, Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    advice.badge,
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                    color = accent,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    advice.title,
                    style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    advice.detail,
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (advice.alreadyApplied) t.sunken else accent)
                    .border(1.dp, if (advice.alreadyApplied) accent.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(50))
                    .clickable(onClick = if (advice.alreadyApplied) onRevert else onApply)
                    .padding(horizontal = 13.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    advice.actionLabel,
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = if (advice.alreadyApplied) accent else Color.White,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (onUpdateConfig != null) {
            var showConfigDialog by remember { mutableStateOf(false) }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(t.border.copy(alpha = 0.6f)))
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon("auto-fix", t.inkMuted, Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    autoLabel,
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    color = t.inkMuted,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable { showConfigDialog = true }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                ) {
                    Text("Rules", style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = autoEnabled,
                    onCheckedChange = { checked ->
                        val next = if (advice.isPeakShift) {
                            config.copy(autoPeakShift = checked)
                        } else {
                            config.copy(autoPrecondition = checked)
                        }
                        onUpdateConfig(next)
                    },
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = accent,
                        checkedThumbColor = Color.White,
                        uncheckedTrackColor = t.sunken,
                        uncheckedBorderColor = t.border,
                        uncheckedThumbColor = Color.White,
                    ),
                )
            }
            if (showConfigDialog) {
                TariffClimateConfigDialog(
                    initial = config,
                    onSave = onUpdateConfig,
                    onClose = { showConfigDialog = false },
                )
            }
        }
    }
}

/** Persistent 24h dismissal store for mould/condensation alerts, synced across Overview, Climate & Area detail. */
object MouldDismissStore {
    private const val PREFS = "mould_dismissed"
    private const val TTL_MS = 24L * 3600L * 1000L
    var revision by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    fun isDismissed(areaId: String, context: android.content.Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        @Suppress("UNUSED_VARIABLE")
        val rev = revision
        val until = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getLong(areaId, 0L)
        return until > nowMs
    }

    fun dismiss(areaId: String, context: android.content.Context, nowMs: Long = System.currentTimeMillis()) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit { putLong(areaId, nowMs + TTL_MS) }
        revision += 1
    }
}

@Composable
internal fun isMouldRiskDismissed(areaId: String): Boolean {
    val rev = MouldDismissStore.revision
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return remember(areaId, rev) { MouldDismissStore.isDismissed(areaId, ctx) }
}

/** Native Tunet Bento strip listing indoor rooms with elevated mould or condensation risk. */
@Composable
internal fun MouldRiskStripCard(
    risks: List<com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk>,
    modifier: Modifier = Modifier,
    onMitigate: ((com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk, Boolean) -> Unit)? = null,
    onOpenArea: ((String) -> Unit)? = null,
) {
    if (risks.isEmpty()) return
    val t = LocalWc.current
    val highCount = risks.count { it.severity == com.houseconsole.app.core.ClimateIntelligence.MouldSeverity.HIGH }
    val headerTint = if (highCount > 0) Color(0xFFD93832) else WcTokens.Amber
    val badge = if (highCount > 0) "$highCount HIGH RISK" else "${risks.size} WATCH"

    WcCard(modifier = modifier, padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(headerTint.copy(alpha = if (t.dark) 0.18f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("water-alert", headerTint, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                val unitPrefs = LocalUnitPrefs.current
                Text(
                    if (unitPrefs.isUsEnglish) "MOLD & CONDENSATION WATCH" else "MOULD & CONDENSATION WATCH",
                    style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
                    color = headerTint,
                )
                Text(
                    "${risks.size} indoor ${if (risks.size == 1) "room" else "rooms"} with high humidity or low dew-point margin",
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(headerTint.copy(alpha = if (t.dark) 0.18f else 0.12f))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Text(
                    badge,
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold),
                    color = headerTint,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            risks.take(4).forEach { risk ->
                MouldRiskRow(risk = risk, onMitigate = onMitigate, onOpenArea = onOpenArea)
            }
        }
    }
}

/** Single-room mould/condensation risk card for Room Detail (`AreaDetail`). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoomMouldRiskCard(
    risk: com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk,
    onMitigate: ((com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk, Boolean) -> Unit)? = null,
) {
    val t = LocalWc.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val isHigh = risk.severity == com.houseconsole.app.core.ClimateIntelligence.MouldSeverity.HIGH
    val accent = if (isHigh) Color(0xFFD93832) else WcTokens.Amber
    val sources = listOfNotNull(
        risk.humiditySourceName.takeIf { it.isNotBlank() }?.let { "Humidity: $it" },
        risk.tempSourceName.takeIf { it.isNotBlank() && it != risk.humiditySourceName }?.let { "Temp: $it" },
    )
    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.18f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("water-alert", accent, Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val unitPrefs = LocalUnitPrefs.current
                val riskWord = if (unitPrefs.isUsEnglish) "MOLD" else "MOULD"
                val dpText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(risk.dewPointC, unitPrefs, 1, includeUnit = false)
                val rmText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(risk.tempC, unitPrefs, 1, includeUnit = false)
                Text(
                    if (isHigh) "$riskWord & CONDENSATION RISK · HIGH" else "HUMIDITY WATCH",
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                    color = accent,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "${risk.humidityPct.roundToInt()}% RH · Dew point $dpText ($rmText room)",
                    style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                )
                if (sources.isNotEmpty()) {
                    Text(
                        "Sensor: ${sources.joinToString(" · ")}",
                        style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = t.ink,
                    )
                }
                Text(
                    risk.reason,
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    risk.guidanceText,
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    color = accent,
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(t.sunken)
                    .clickable { MouldDismissStore.dismiss(risk.areaId, ctx) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Dismiss alert", tint = t.inkMuted, modifier = Modifier.size(15.dp))
            }
        }
        val hasActions = risk.alreadyMitigating || (onMitigate != null && ((risk.exhaustEntityId != null && !risk.exhaustIsOn) || risk.dryClimateId != null))
        if (hasActions) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (risk.alreadyMitigating) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF14B8A6).copy(alpha = if (t.dark) 0.18f else 0.12f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            if (risk.exhaustIsOn) "Exhaust On" else "Drying",
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = Color(0xFF14B8A6),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else if (onMitigate != null) {
                    if (risk.exhaustEntityId != null && !risk.exhaustIsOn) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(accent)
                                .clickable { onMitigate(risk, false) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text("Exhaust On", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                        }
                    }
                    if (risk.dryClimateId != null) {
                        val primary = risk.exhaustEntityId == null || risk.exhaustIsOn
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (primary) Color(0xFF14B8A6) else t.sunken)
                                .border(1.dp, if (primary) Color.Transparent else Color(0xFF14B8A6).copy(alpha = 0.45f), RoundedCornerShape(50))
                                .clickable { onMitigate(risk, true) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                "Dry 1h",
                                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = if (primary) Color.White else Color(0xFF14B8A6),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MouldRiskRow(
    risk: com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk,
    onMitigate: ((com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk, Boolean) -> Unit)?,
    onOpenArea: ((String) -> Unit)?,
) {
    val t = LocalWc.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val isHigh = risk.severity == com.houseconsole.app.core.ClimateIntelligence.MouldSeverity.HIGH
    val accent = if (isHigh) Color(0xFFD93832) else WcTokens.Amber
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(13.dp))
            .let { mod -> if (onOpenArea != null) mod.clickable { onOpenArea(risk.areaId) } else mod }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            val unitPrefs = LocalUnitPrefs.current
            val dpText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(risk.dewPointC, unitPrefs, 1, includeUnit = false)
            val rmText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(risk.tempC, unitPrefs, 1, includeUnit = false)
            Text(
                "${risk.areaName} · ${risk.humidityPct.roundToInt()}% RH",
                style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                color = t.ink,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append("Dew $dpText · $rmText room")
                    if (risk.humiditySourceName.isNotBlank()) append(" · ${risk.humiditySourceName}")
                },
                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                color = t.inkMuted,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                risk.guidanceText,
                style = WcType.bodySm.copy(fontSize = 11.sp),
                color = accent,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (risk.alreadyMitigating) {
            Text(
                if (risk.exhaustIsOn) "Exhaust On" else "Drying",
                style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                color = Color(0xFF14B8A6),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        } else if (onMitigate != null) {
            val actLabel = risk.primaryActionLabel
            if (actLabel != null) {
                val preferDry = risk.exhaustEntityId == null || risk.exhaustIsOn
                val btnTint = if (preferDry) Color(0xFF14B8A6) else accent
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(btnTint.copy(alpha = if (t.dark) 0.20f else 0.14f))
                        .border(1.dp, btnTint.copy(alpha = 0.42f), RoundedCornerShape(50))
                        .clickable { onMitigate(risk, preferDry) }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Text(
                        actLabel,
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                        color = btnTint,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(t.surface)
                .clickable { MouldDismissStore.dismiss(risk.areaId, ctx) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = t.inkMuted, modifier = Modifier.size(14.dp))
        }
    }
}

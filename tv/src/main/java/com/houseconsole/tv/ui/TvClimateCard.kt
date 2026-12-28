package com.houseconsole.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Blinds
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.ToggleOn
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.tv.core.TvDomainResolver
import com.houseconsole.tv.core.TvEntity
import com.houseconsole.tv.core.TvHaClient
import com.houseconsole.tv.core.TvLiveState
import com.houseconsole.tv.core.TvRoomSummary
import com.houseconsole.tv.core.TvSensitiveActionPolicy
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun WeatherMetric(label: String, value: String) {
    Column(horizontalAlignment = Alignment.End) {
        Text(label, style = TvType.eyebrow.copy(fontSize = 10.sp), color = TvColors.InkDim)
        Text(value, style = TvType.h2, color = TvColors.Ink)
    }
}

@Composable
fun TvClimateCard(
    entity: TvEntity,
    ha: TvHaClient,
    autoOffText: String? = null,
    haIsFahrenheit: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val mode = entity.state.lowercase()
    val active = entity.available && mode != "off"
    val isFah = haIsFahrenheit || entity.str("temperature_unit")?.contains("F", ignoreCase = true) == true ||
        ((entity.dbl("min_temp") ?: 0.0) > 40.0 || (entity.dbl("max_temp") ?: 0.0) > 45.0)
    val minTemp = entity.dbl("min_temp") ?: if (isFah) 50.0 else 16.0
    val maxTemp = (entity.dbl("max_temp") ?: if (isFah) 90.0 else 30.0).coerceAtLeast(minTemp + 1.0)
    val stepTemp = entity.dbl("target_temp_step")?.takeIf { it > 0.0 } ?: if (isFah) 1.0 else 0.5
    val target = entity.dbl("temperature") ?: if (isFah) 72.0 else 22.0
    val current = entity.dbl("current_temperature")
    val modes = entity.strings("hvac_modes").ifEmpty { listOf("off", "cool", "heat", "dry", "auto") }

    val accent = when (mode) {
        "cool" -> TvColors.Sky
        "heat" -> TvColors.Amber
        "dry" -> TvColors.Teal
        "auto", "heat_cool" -> TvColors.Emerald
        else -> TvColors.InkDim
    }
    val icon = when (mode) {
        "cool" -> Icons.Filled.AcUnit
        "heat" -> Icons.Filled.Whatshot
        "dry" -> Icons.Filled.WaterDrop
        else -> Icons.Filled.Thermostat
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TvFocusCard(
            onClick = {
                val idx = modes.indexOf(mode).coerceAtLeast(0)
                val nextMode = modes[(idx + 1) % modes.size]
                scope.launch {
                    ha.callService("climate", "set_hvac_mode", entity.id, mapOf("hvac_mode" to JsonPrimitive(nextMode)))
                }
            },
            accent = if (active) accent else TvColors.Sky,
            active = active,
            modifier = Modifier.fillMaxWidth().height(98.dp),
        ) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = accent, modifier = Modifier.size(22.dp))
                    Text(
                        listOfNotNull(mode.replace('_', ' ').uppercase(), autoOffText?.uppercase()).joinToString(" · "),
                        style = TvType.eyebrow,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column {
                    Text(entity.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                        Text(
                            if (stepTemp >= 1.0 || target % 1.0 == 0.0) "${target.roundToInt()}°" else "%.1f°".format(target),
                            style = TvType.h2,
                            color = if (active) TvColors.Ink else TvColors.InkMuted,
                            maxLines = 1,
                            softWrap = false,
                        )
                        current?.let { c ->
                            Text("Now ${c.roundToInt()}°", style = TvType.bodySm, color = TvColors.InkMuted, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
        val stepTag = if (stepTemp >= 1.0) "${stepTemp.roundToInt()}°" else "%.1f°".format(stepTemp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvStepPill("−$stepTag", accent, Modifier.weight(1f)) {
                val next = (target - stepTemp).coerceAtLeast(minTemp)
                scope.launch {
                    ha.callService("climate", "set_temperature", entity.id, mapOf("temperature" to JsonPrimitive(next)))
                }
            }
            TvStepPill("+$stepTag", accent, Modifier.weight(1f)) {
                val next = (target + stepTemp).coerceAtMost(maxTemp)
                scope.launch {
                    ha.callService("climate", "set_temperature", entity.id, mapOf("temperature" to JsonPrimitive(next)))
                }
            }
        }
    }
}

@Composable
internal fun TvStepPill(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .height(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) accent.copy(alpha = 0.25f) else TvColors.Surface)
            .border(if (focused) 2.dp else 1.dp, if (focused) accent else TvColors.Border, RoundedCornerShape(10.dp))
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TvType.bodySm.copy(fontWeight = FontWeight.Bold), color = if (focused) TvColors.Ink else TvColors.InkMuted)
    }
}

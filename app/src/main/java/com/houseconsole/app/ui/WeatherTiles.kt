package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Umbrella
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

internal fun weatherSkyPalette(cond: String?): Pair<Color, Color> = when (cond) {
    "clear-night", "partlycloudy-night" -> Color(0xFF141B3A) to Color(0xFF283566)
    "rainy", "pouring" -> Color(0xFF1F304D) to Color(0xFF39557D)
    "lightning", "lightning-rainy" -> Color(0xFF251D44) to Color(0xFF473778)
    "cloudy", "fog" -> Color(0xFF383B42) to Color(0xFF566882)
    "partlycloudy" -> Color(0xFF283E88) to Color(0xFF4F69C6)
    else -> Color(0xFF233986) to Color(0xFF4A64C4) // crisp sunny royal blue (like Pixel Weather)
}

@Composable
internal fun WeatherHeroCard(
    station: String,
    updated: String?,
    sourceBadge: String,
    cond: String?,
    tempText: String?,
    feelsLikeText: String?,
    hiText: String?,
    loText: String?,
    modifier: Modifier = Modifier,
) {
    val (skyTop, skyBot) = weatherSkyPalette(cond)
    val iconTint = if (cond == "sunny" || cond == "partlycloudy") Color(0xFFFACC15) else Color.White
    BoxWithConstraints(
        modifier
            .rise()
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.verticalGradient(listOf(skyTop, skyBot))),
    ) {
        val wide = maxWidth >= 600.dp
        Canvas(Modifier.matchParentSize()) {
            val orbCenter = Offset(size.width * 0.88f, size.height * if (wide) 0.35f else 0.18f)
            val glowR = size.width * if (wide) 0.36f else 0.55f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.08f), Color.Transparent),
                    center = orbCenter,
                    radius = glowR,
                ),
                radius = glowR,
                center = orbCenter,
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.08f),
                radius = glowR * 1.31f,
                center = orbCenter,
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }

        if (wide) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            station,
                            style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 3.dp),
                        ) {
                            Text(sourceBadge, style = WcType.label.copy(fontSize = 11.sp), color = Color.White.copy(alpha = 0.9f), maxLines = 1, softWrap = false)
                        }
                        if (updated != null) {
                            Text(
                                updated,
                                style = WcType.bodySm,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WxIcon(cond, iconTint, 24.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(Wx.label(cond), style = WcType.headlineSm.copy(fontWeight = FontWeight.Medium), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val meta = buildList {
                        feelsLikeText?.let { add("Feels like $it") }
                        add("High ${hiText ?: "—"}")
                        add("Low ${loText ?: "—"}")
                    }.joinToString(" · ")
                    Text(meta, style = WcType.bodySm.copy(fontSize = 14.5.sp), color = Color.White.copy(alpha = 0.84f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TweenText(
                    tempText ?: "—",
                    WcType.headlineXl.copy(fontSize = 68.sp, lineHeight = 72.sp, fontWeight = FontWeight.Light),
                    Color.White,
                )
            }
        } else {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            station,
                            style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (updated != null) {
                            Text(
                                updated,
                                style = WcType.bodySm,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(sourceBadge, style = WcType.label.copy(fontSize = 11.sp), color = Color.White.copy(alpha = 0.9f), maxLines = 1, softWrap = false)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WxIcon(cond, iconTint, 28.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(Wx.label(cond), style = WcType.headlineSm.copy(fontWeight = FontWeight.Medium), color = Color.White)
                }
                TweenText(
                    tempText ?: "—",
                    WcType.headlineXl.copy(fontSize = 96.sp, lineHeight = 102.sp, fontWeight = FontWeight.Light),
                    Color.White,
                )
                feelsLikeText?.let {
                    Text("Feels like $it", style = WcType.body.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium), color = Color.White.copy(alpha = 0.92f))
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "High ${hiText ?: "—"}  ·  Low ${loText ?: "—"}",
                    style = WcType.body.copy(fontSize = 16.sp),
                    color = Color.White.copy(alpha = 0.78f),
                )
            }
        }
    }
}

@Composable
internal fun WeatherMetricTilesGrid(
    tiles: List<Pair<Boolean, @Composable (Modifier) -> Unit>>,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.rise().fillMaxWidth()) {
        val cols = if (maxWidth >= 600.dp) 4 else 2
        val gap = if (cols >= 4) 12.dp else 14.dp
        val colW = (maxWidth - gap * (cols - 1)) / cols
        val tileH = if (cols >= 4) colW.coerceIn(168.dp, 204.dp) else colW.coerceAtMost(210.dp)
        val circleSize = minOf(colW, tileH)

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
            tiles.chunked(cols).forEach { rowTiles ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    rowTiles.forEach { (isCircular, content) ->
                        if (isCircular) {
                            Box(Modifier.weight(1f).height(tileH), contentAlignment = Alignment.Center) {
                                content(Modifier.size(circleSize))
                            }
                        } else {
                            content(Modifier.weight(1f).height(tileH))
                        }
                    }
                    repeat(cols - rowTiles.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun SectionTitle(icon: ImageVector, text: String) {
    val t = LocalWc.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = t.ink, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = WcType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp), color = t.ink)
    }
}

@Composable
internal fun PrecipitationTile(rainMm: Double?, chancePct: Double?, raining: Boolean?, modifier: Modifier) {
    val t = LocalWc.current
    Box(modifier.clip(RoundedCornerShape(26.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(26.dp)).padding(16.dp)) {
        val unitPrefs = LocalUnitPrefs.current
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Umbrella, null, tint = Color(0xFF588DFF), modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("Precipitation", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                val precipVal = rainMm?.let { mm ->
                    val d = com.houseconsole.app.core.HouseUnits.mmToDisplay(mm, unitPrefs.isImperialDistance)
                    if (unitPrefs.isImperialDistance) {
                        if (mm > 0 && d < 0.01) "<0.01" else "%.2f".format(Locale.US, d)
                    } else {
                        if (mm > 0 && d < 0.2) "<0.2" else "%.1f".format(Locale.US, d).removeSuffix(".0")
                    }
                }
                TweenText(
                    precipVal ?: "—",
                    WcType.headlineXl.copy(fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Medium),
                    t.ink,
                )
                if (rainMm != null) {
                    Text(" ${unitPrefs.precipUnit}", style = WcType.body.copy(fontSize = 16.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            Text(
                when {
                    raining == true -> "Raining now"
                    chancePct != null -> "${chancePct.roundToInt()}% chance today"
                    else -> "Rain since 9 am"
                },
                style = WcType.bodySm,
                color = if (raining == true) Color(0xFF588DFF) else t.inkMuted,
                maxLines = 2,
            )
        }
    }
}

package com.houseconsole.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Subject
import androidx.compose.material.icons.filled.Umbrella
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class Hour(val time: Long, val temp: Double?, val cond: String?, val rainChance: Double?, val rainMm: Double)
data class Day(val time: Long, val hi: Double?, val lo: Double?, val cond: String?, val rainChance: Double?)

private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
private fun ms(o: JsonObject) = runCatching { ZonedDateTime.parse(o.s("datetime")).toInstant().toEpochMilli() }.getOrDefault(0L)

/** The console's weather words and colours (weather-tab.js). */
object Wx {
    fun color(c: String?) = when (c) {
        "sunny" -> Color(0xFFDF840C)
        "clear-night", "partlycloudy-night" -> Color(0xFF6366F1)
        "partlycloudy" -> Color(0xFFDF840C)
        "rainy", "pouring" -> Color(0xFF588DFF)
        "lightning", "lightning-rainy" -> Color(0xFF8B5CF6)
        "snowy", "snowy-rainy" -> Color(0xFF1684C4)
        "windy", "windy-variant" -> Color(0xFF14B8A6)
        else -> Color(0xFF63625D)
    }

    fun label(c: String?) = com.houseconsole.app.core.EntityResolver.formatWeatherCondition(c) ?: "—"

    fun hourLabel(t: Long, zone: ZoneId = ZoneId.systemDefault(), use12Hour: Boolean = true): String {
        val h = Instant.ofEpochMilli(t).atZone(zone).hour
        return if (use12Hour) "${if (h % 12 == 0) 12 else h % 12} ${if (h < 12) "am" else "pm"}" else "%02d:00".format(h)
    }
    fun timeLabel(t: Long, zone: ZoneId = ZoneId.systemDefault(), use12Hour: Boolean = true): String {
        val z = Instant.ofEpochMilli(t).atZone(zone)
        return if (use12Hour) "${if (z.hour % 12 == 0) 12 else z.hour % 12}:%02d ${if (z.hour < 12) "am" else "pm"}".format(z.minute) else "%02d:%02d".format(z.hour, z.minute)
    }
    fun uv(uv: Double?) = when {
        uv == null -> "—" to Color(0xFF9CA3AF)
        uv < 3 -> "Low" to Color(0xFF13A46D)
        uv < 6 -> "Moderate" to Color(0xFFEAB308)
        uv < 8 -> "High" to Color(0xFFF97316)
        uv < 11 -> "Very high" to Color(0xFFD93832)
        else -> "Extreme" to Color(0xFF6C5CE0)
    }

    fun humidity(p: Double?) = when {
        p == null -> ""
        p < 30 -> "Dry"
        p <= 60 -> "Comfortable"
        p <= 80 -> "Humid"
        else -> "Very humid"
    }

    fun dew(t: Double?, rh: Double?): Double? {
        if (t == null || rh == null || rh <= 0) return null
        val g = Math.log(rh / 100) + 17.62 * t / (243.12 + t)
        return Math.round(243.12 * g / (17.62 - g) * 10) / 10.0
    }

    fun aqi(a: Double?) = when {
        a == null -> "No data" to Color(0xFF9CA3AF)
        a <= 50 -> "Good" to Color(0xFF13A46D)
        a <= 100 -> "Moderate" to Color(0xFFEAB308)
        a <= 150 -> "Poor" to Color(0xFFF97316)
        else -> "Unhealthy" to Color(0xFFD93832)
    }

    fun rainLevel(h: Hour): Int {
        val c = h.rainChance ?: 100.0
        if (c < 40) return 0
        val e = h.rainMm * c / 100
        return if (e >= 4) 3 else if (e >= 1) 2 else 1
    }

    private val CARDINALS = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")

    fun bearing(dir: String?): Double? {
        if (dir.isNullOrBlank()) return null
        dir.toDoubleOrNull()?.let { return (it % 360 + 360) % 360 }
        val i = CARDINALS.indexOf(dir.trim().uppercase())
        return if (i < 0) null else i * 22.5
    }

    fun cardinal(bearingDeg: Double): String {
        val norm = CompassMath.normalizeDegrees(bearingDeg)
        val idx = ((norm + 11.25) / 22.5).toInt() % 16
        return CARDINALS[idx]
    }

    fun partOfDay(t: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val z = Instant.ofEpochMilli(t).atZone(zone)
        val tomorrow = z.toLocalDate() != Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val h = z.hour
        return when {
            h < 5 -> if (tomorrow) "overnight" else "tonight"
            h < 12 -> if (tomorrow) "tomorrow morning" else "this morning"
            h < 17 -> if (tomorrow) "tomorrow afternoon" else "this afternoon"
            h < 21 -> if (tomorrow) "tomorrow evening" else "this evening"
            else -> "tonight"
        }
    }

    /** rainBrief: headline and one line for the next 12 hours. */
    fun rainBrief(hourly: List<Hour>, now: Long, raining: Boolean?, zone: ZoneId = ZoneId.systemDefault(), use12Hour: Boolean = true): Triple<String, String, List<Int>> {
        val hours = hourly.take(12)
        if (hours.isEmpty()) {
            return Triple(
                if (raining == true) "Rain now" else "Forecast unavailable",
                if (raining == true) "Rainfall detected at home" else "No hourly forecast data available yet",
                emptyList(),
            )
        }
        val levels = hours.map(::rainLevel).toMutableList()
        if (hours[0].time <= now) {
            if (raining == false) levels[0] = 0
            if (raining == true && levels[0] == 0) levels[0] = 1
        }
        val first = levels.indexOfFirst { it > 0 }
        if (first < 0) return Triple("No rain expected", "Dry for the next ${hours.size} hours", levels)
        var last = first
        while (last + 1 < levels.size && levels[last + 1] > 0) last++
        val words = listOf("", "light", "moderate", "heavy")
        val run = levels.subList(first, last + 1)
        val kind = if (run.min() == run.max()) words[run.min()] else "${words[run.min()]} to ${words[run.max()]}"
        val start = hours[first].time
        val nowish = start <= now && raining != false
        val tail = if (last == hours.size - 1) "continuing past ${hourLabel(hours[last].time, zone, use12Hour)}" else "until ${hourLabel(hours[last].time + 3_600_000, zone, use12Hour)}"
        return Triple(
            if (nowish) "Rain now" else "Rain expected ${partOfDay(start, now, zone)}",
            "${kind.replaceFirstChar(Char::uppercase)} rain ${if (nowish) "now" else "from ${hourLabel(start, zone, use12Hour)}"} $tail",
            levels,
        )
    }
}

/** Expressive scalloped burst shape (like Pixel Weather's UV & Visibility badges). */
private class ScallopShape(private val lobes: Int = 12, private val depth: Float = 0.065f) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val baseR = minOf(cx, cy) * (1f - depth)
        val amp = minOf(cx, cy) * depth
        val steps = lobes * 16
        val path = Path().apply {
            for (i in 0..steps) {
                val a = (i.toDouble() / steps) * 2.0 * PI
                val r = baseR + amp * cos(lobes * a).toFloat()
                val x = cx + r * cos(a).toFloat()
                val y = cy + r * sin(a).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        return Outline.Generic(path)
    }
}

private fun skyPalette(cond: String?): Pair<Color, Color> = when (cond) {
    "clear-night", "partlycloudy-night" -> Color(0xFF141B3A) to Color(0xFF283566)
    "rainy", "pouring" -> Color(0xFF1F304D) to Color(0xFF39557D)
    "lightning", "lightning-rainy" -> Color(0xFF251D44) to Color(0xFF473778)
    "cloudy", "fog" -> Color(0xFF383B42) to Color(0xFF566882)
    "partlycloudy" -> Color(0xFF283E88) to Color(0xFF4F69C6)
    else -> Color(0xFF233986) to Color(0xFF4A64C4) // crisp sunny royal blue (like Pixel Weather)
}

/** The redesigned Pixel Weather–inspired Weather tab. */
@Composable
fun WeatherTab(
    entities: Map<String, Entity>,
    online: Boolean = true,
    weatherFacts: WeatherFacts? = null,
    onRun: (List<Triple<String, String, JsonObject>>) -> Unit = {},
    load: suspend (String) -> List<JsonObject>,
) {
    val t = LocalWc.current
    val homeTimeZone = LocalHomeZone.current
    var hourly by remember { mutableStateOf<List<Hour>>(emptyList()) }
    var daily by remember { mutableStateOf<List<Day>>(emptyList()) }
    LaunchedEffect(online) {
        if (!online) return@LaunchedEffect
        while (true) {
            runCatching { hourly = load("hourly").map { Hour(ms(it), it.d("temperature"), it.s("condition"), it.d("precipitation_probability"), it.d("precipitation") ?: 0.0) } }
            runCatching { daily = load("daily").map { Day(ms(it), it.d("temperature"), it.d("templow"), it.s("condition"), it.d("precipitation_probability")) } }
            delay(15 * 60_000)
        }
    }

    fun num(id: String) = entities[id]?.state?.toDoubleOrNull()
    fun str(id: String) = entities[id]?.state?.takeIf { it !in setOf("unknown", "unavailable", "None", "") }

    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val unitPrefs = LocalUnitPrefs.current
    val now = System.currentTimeMillis()
    val fc = com.houseconsole.app.core.EntityResolver.weather(cfg, entities)
    val cond = com.houseconsole.app.core.EntityResolver.currentWeatherCondition(cfg, entities)
    val weatherUnit = com.houseconsole.app.core.EntityResolver.currentWeatherTempUnit(cfg, entities)
    fun fmtWeatherTemp(v: Double?, srcUnit: String? = weatherUnit) = v?.let {
        com.houseconsole.app.core.HouseUnits.formatEntityTemp(it, srcUnit, unitPrefs, decimals = 0, includeUnit = false)
    }
    val tempC = com.houseconsole.app.core.EntityResolver.currentWeatherTempC(cfg, entities, unitPrefs.haIsFahrenheit)
    val temp = com.houseconsole.app.core.EntityResolver.currentWeatherTemp(cfg, entities)
    val feelsLike = num("sensor.bom_weather_feels_like") ?: fc?.double("apparent_temperature")
    val hiToday = num("sensor.bom_weather_max_today") ?: daily.firstOrNull()?.hi
    val hiSrcUnit = if (num("sensor.bom_weather_max_today") != null) entities["sensor.bom_weather_max_today"]?.str("unit_of_measurement") else weatherUnit
    val loToday = num("sensor.bom_weather_min_today") ?: daily.firstOrNull()?.lo
    val loSrcUnit = if (num("sensor.bom_weather_min_today") != null) entities["sensor.bom_weather_min_today"]?.str("unit_of_measurement") else weatherUnit
    val station = str("sensor.bom_weather_station") ?: fc?.name ?: com.houseconsole.app.core.EntityResolver.homeName(cfg, entities)
    val sourceBadge = when {
        entities.keys.any { it.startsWith("sensor.bom_weather_") } && (fc == null || fc.id.contains("bom", ignoreCase = true)) -> "BOM"
        fc?.id?.contains("nws", ignoreCase = true) == true -> "NWS"
        fc?.id?.contains("pirate", ignoreCase = true) == true -> "PirateWeather"
        fc?.id?.contains("openweather", ignoreCase = true) == true -> "OpenWeather"
        fc?.id?.contains("tempest", ignoreCase = true) == true -> "Tempest"
        fc?.id?.contains("canada", ignoreCase = true) == true -> "Env Canada"
        else -> fc?.str("attribution")?.takeIf { it.isNotBlank() && it.length <= 18 } ?: "Weather"
    }
    val updated = str("sensor.bom_weather_updated")?.let { u ->
        runCatching { "Updated at ${Wx.timeLabel(ZonedDateTime.parse(u).toInstant().toEpochMilli(), homeTimeZone, unitPrefs.use12HourClock)}" }.getOrNull()
    }
    val upcoming = hourly.filter { it.time > now - 3_600_000 }

    val warnEntity = entities["sensor.bom_weather_warnings"]
    val warnings = (warnEntity?.attrs?.get("warnings") as? JsonArray)?.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val title = obj.s("short_title") ?: obj.s("title") ?: return@mapNotNull null
        val body = obj.s("title")?.takeIf { it != title } ?: obj.s("phase") ?: ""
        title to body
    }.orEmpty()

    val rainMm = num("sensor.bom_weather_rain_since_9am")?.let { raw ->
        val u = entities["sensor.bom_weather_rain_since_9am"]?.str("unit_of_measurement")?.trim()?.lowercase(Locale.US)
        if (u == "in" || u == "inch" || u == "inches") raw / 0.0393701 else raw
    }
    val rainChance = num("sensor.bom_weather_rain_chance_today")
    val raining = entities["binary_sensor.bom_weather_raining"]?.state?.let { it == "on" }
    val homeZone = entities["zone.home"]
    val homeLat = homeZone?.double("latitude")
    val homeLon = homeZone?.double("longitude")
    val windEnt = entities["sensor.bom_weather_wind_speed"] ?: entities["sensor.openweathermap_wind_speed"]
    val rawWindSpeed = windEnt?.state?.toDoubleOrNull() ?: fc?.double("wind_speed")
    val windUnitAttr = windEnt?.str("unit_of_measurement") ?: fc?.str("wind_speed_unit")
    val windKmh = rawWindSpeed?.let { com.houseconsole.app.core.HouseUnits.speedToKmh(it, windUnitAttr, unitPrefs.isImperialDistance && fc != null) }
    val rawWindGust = num("sensor.bom_weather_wind_gust") ?: fc?.double("wind_gust_speed")
    val windGustKmh = rawWindGust?.let { com.houseconsole.app.core.HouseUnits.speedToKmh(it, windUnitAttr, unitPrefs.isImperialDistance && fc != null) }
    val windDir = str("sensor.bom_weather_wind_direction")
    val windBearing = Wx.bearing(windDir) ?: num("sensor.openweathermap_wind_direction") ?: fc?.double("wind_bearing")
    val uv = cfg.entities.uvEntity.takeIf { it.isNotBlank() }?.let { num(it) }
        ?: num("sensor.bom_weather_uv_index")
        ?: num("sensor.forecast_uv_index")
        ?: fc?.double("uv_index")
    val aqi = cfg.entities.aqiEntity.takeIf { it.isNotBlank() }?.let { num(it) }
        ?: entities.values.firstOrNull { it.domain == "sensor" && it.str("device_class") == "aqi" && it.state.toDoubleOrNull() != null }?.state?.toDoubleOrNull()
    val rh = num("sensor.bom_weather_humidity") ?: fc?.double("humidity")
    val visKm = num("sensor.openweathermap_visibility")?.let { it / 1000.0 }
        ?: fc?.double("visibility")?.let { v ->
            com.houseconsole.app.core.HouseUnits.distanceToKm(v, fc.str("visibility_unit"), unitPrefs.isImperialDistance)
        }
    val pressureEnt = entities["sensor.openweathermap_pressure"]
    val rawPressure = pressureEnt?.state?.toDoubleOrNull() ?: fc?.double("pressure")
    val pressureUnitAttr = pressureEnt?.str("unit_of_measurement") ?: fc?.str("pressure_unit")
    val pressureHpa = rawPressure?.let { com.houseconsole.app.core.HouseUnits.pressureToHpa(it, pressureUnitAttr) }

    TabGrid(480.dp) {
        // 1. Atmospheric Sky Hero Card
        item(span = FullLine) {
            val (skyTop, skyBot) = skyPalette(cond)
            Box(
                Modifier
                    .rise()
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(Brush.verticalGradient(listOf(skyTop, skyBot))),
            ) {
                // Soft atmospheric sun/moon halo glow in top-right (matching Pixel Weather)
                Canvas(Modifier.matchParentSize()) {
                    val orbCenter = Offset(size.width * 0.88f, size.height * 0.18f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.08f), Color.Transparent),
                            center = orbCenter,
                            radius = size.width * 0.55f,
                        ),
                        radius = size.width * 0.55f,
                        center = orbCenter,
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.08f),
                        radius = size.width * 0.72f,
                        center = orbCenter,
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }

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
                        WxIcon(cond, if (cond == "sunny" || cond == "partlycloudy") Color(0xFFFACC15) else Color.White, 28.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(Wx.label(cond), style = WcType.headlineSm.copy(fontWeight = FontWeight.Medium), color = Color.White)
                    }

                    TweenText(
                        fmtWeatherTemp(temp) ?: "—",
                        WcType.headlineXl.copy(fontSize = 96.sp, lineHeight = 102.sp, fontWeight = FontWeight.Light),
                        Color.White,
                    )

                    feelsLike?.let {
                        Text("Feels like ${fmtWeatherTemp(it) ?: "—"}", style = WcType.body.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium), color = Color.White.copy(alpha = 0.92f))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "High ${fmtWeatherTemp(hiToday, hiSrcUnit) ?: "—"}  ·  Low ${fmtWeatherTemp(loToday, loSrcUnit) ?: "—"}",
                        style = WcType.body.copy(fontSize = 16.sp),
                        color = Color.White.copy(alpha = 0.78f),
                    )
                }
            }
        }

        // 2. BOM Weather Warnings (if any active)
        if (warnings.isNotEmpty()) {
            item(span = FullLine) {
                WcCard(padding = 20.dp) {
                    warnings.forEachIndexed { idx, (title, body) ->
                        if (idx > 0) Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Warning, null, tint = Color(0xFFF87171), modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(title, style = WcType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp), color = Color(0xFFF87171))
                        }
                        if (body.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(body, style = WcType.bodySm.copy(fontSize = 14.sp), color = t.ink)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Bureau of Meteorology", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkDim, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
            }
        }

        // 2b. Predictive Solar Climate Planner (Pre-cool / Pre-heat on free solar + high battery)
        val thermalAdvice = solarThermalAdvice(weatherFacts, entities, unitPrefs)
        if (thermalAdvice != null) {
            item(span = FullLine) {
                ThermalAdviceCard(thermalAdvice, onRun)
            }
        }

        // 3. Hourly Forecast Card
        item(span = FullLine) {
            WcCard(padding = 20.dp) {
                SectionTitle(Icons.Filled.Schedule, "Hourly forecast")
                Spacer(Modifier.height(16.dp))
                if (upcoming.isEmpty()) {
                    Text(
                        "Hourly forecast unavailable",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(upcoming.take(24), key = { it.time }) { h ->
                            val isNow = h == upcoming.firstOrNull()
                            Column(Modifier.width(54.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    fmtWeatherTemp(h.temp) ?: "—",
                                    style = WcType.body.copy(fontWeight = if (isNow) FontWeight.Bold else FontWeight.Medium, fontSize = 17.sp),
                                    color = t.ink,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                WxIcon(h.cond, Wx.color(h.cond), 28.dp, Modifier.padding(vertical = 10.dp))
                                val rc = h.rainChance?.roundToInt() ?: 0
                                Text(
                                    if (rc >= 10) "$rc%" else "",
                                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
                                    color = Color(0xFF588DFF),
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.height(16.dp),
                                )
                                Text(
                                    if (isNow) "Now" else Wx.hourLabel(h.time, homeTimeZone, unitPrefs.use12HourClock),
                                    style = WcType.bodySm.copy(fontWeight = if (isNow) FontWeight.Bold else FontWeight.Normal, fontSize = 13.sp),
                                    color = if (isNow) t.ink else t.inkMuted,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. 7-Day Forecast Pill Capsules
        item(span = FullLine) {
            WcCard(padding = 20.dp) {
                SectionTitle(
                    Icons.Filled.CalendarMonth,
                    if (daily.isEmpty()) "Daily forecast" else "${daily.size.coerceAtMost(10)}-day forecast",
                )
                Spacer(Modifier.height(16.dp))
                if (daily.isEmpty()) {
                    Text(
                        "Daily forecast unavailable",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(daily.take(10), key = { it.time }) { d ->
                            val currentLocale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
                            val z = Instant.ofEpochMilli(d.time).atZone(homeTimeZone)
                            val isToday = z.toLocalDate() == ZonedDateTime.now(homeTimeZone).toLocalDate()
                            val dayName = if (isToday) "Today" else DateTimeFormatter.ofPattern("EEE", currentLocale).format(z)
                            val pillBg = if (isToday) t.accent.copy(alpha = if (t.dark) 0.16f else 0.10f) else t.sunken
                            val pillBorder = if (isToday) t.accent.copy(alpha = 0.55f) else t.border
                            Column(
                                Modifier
                                    .width(76.dp)
                                    .clip(RoundedCornerShape(38.dp))
                                    .background(pillBg)
                                    .border(1.dp, pillBorder, RoundedCornerShape(38.dp))
                                    .padding(vertical = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(fmtWeatherTemp(d.hi) ?: "—", style = WcType.body.copy(fontWeight = FontWeight.Bold, fontSize = 17.sp), color = t.ink, maxLines = 1, softWrap = false)
                                Text(fmtWeatherTemp(d.lo) ?: "", style = WcType.bodySm.copy(fontSize = 14.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                                WxIcon(d.cond, Wx.color(d.cond), 28.dp, Modifier.padding(vertical = 10.dp))
                                Text(
                                    d.rainChance?.let { "${it.roundToInt()}%" } ?: "",
                                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                    color = Color(0xFF588DFF),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(dayName, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp), color = t.ink, maxLines = 1, softWrap = false)
                                Text(if (unitPrefs.isUsEnglish) "${z.monthValue}/${z.dayOfMonth}" else "${z.dayOfMonth}/${z.monthValue}", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkDim, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }

        // 5. Expressive Metric Tiles — Row 1: Precipitation + Circular Wind
        item {
            Row(Modifier.rise().fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PrecipitationTile(rainMm, rainChance, raining, Modifier.weight(1f).aspectRatio(1f))
                WindCircleTile(windKmh, windDir, windBearing, windGustKmh, homeLat, homeLon, Modifier.weight(1f).aspectRatio(1f))
            }
        }

        // 6. Expressive Metric Tiles — Row 2: Sunrise/Sunset + Scalloped UV Index
        item {
            Row(Modifier.rise().fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                SunHorizonTile(entities["sun.sun"], now, Modifier.weight(1f).aspectRatio(1f))
                UvScallopTile(uv, Modifier.weight(1f).aspectRatio(1f))
            }
        }

        // 7. Expressive Metric Tiles — Row 3: Air Quality + Scalloped Visibility
        item {
            Row(Modifier.rise().fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AirQualityTile(aqi, Modifier.weight(1f).aspectRatio(1f))
                VisibilityCircleTile(visKm, Modifier.weight(1f).aspectRatio(1f))
            }
        }

        // 8. Expressive Metric Tiles — Row 4: Wavy Humidity + Circular Pressure Gauge
        item {
            Row(Modifier.rise().fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                HumidityWaveTile(rh, Wx.dew(tempC, rh), Modifier.weight(1f).aspectRatio(1f))
                PressureGaugeTile(pressureHpa, Modifier.weight(1f).aspectRatio(1f))
            }
        }

        // 9. Today's Summary & 12h Rain Outlook
        item(span = FullLine) {
            WcCard(padding = 20.dp) {
                val (title, detail, levels) = Wx.rainBrief(upcoming, now, raining, homeTimeZone, unitPrefs.use12HourClock)
                SectionTitle(Icons.Filled.Subject, "Today's outlook")
                str("sensor.bom_weather_forecast_today")?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, style = WcType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.Medium), color = t.ink)
                }
                Spacer(Modifier.height(6.dp))
                Text("$title · $detail", style = WcType.bodySm.copy(fontSize = 14.sp), color = t.inkMuted)
                val next12 = upcoming.take(12)
                if (next12.isNotEmpty()) {
                    val hasChance = next12.any { it.rainChance != null }
                    val peakPct = next12.mapNotNull { it.rainChance }.maxOrNull()?.roundToInt()
                    val totalMm = next12.sumOf { it.rainMm }
                    val maxMm = next12.maxOfOrNull { it.rainMm }?.coerceAtLeast(1.0) ?: 1.0
                    val maxDisp = com.houseconsole.app.core.HouseUnits.mmToDisplay(maxMm, unitPrefs.isImperialDistance)
                    val maxMmLabel = if (unitPrefs.isImperialDistance) {
                        "%.1f".format(Locale.US, maxDisp) + unitPrefs.precipUnit
                    } else {
                        (if (maxMm >= 2.0) "${Math.ceil(maxMm).toInt()}" else "%.1f".format(Locale.US, maxMm).removeSuffix(".0")) + "mm"
                    }
                    val totalDisp = com.houseconsole.app.core.HouseUnits.mmToDisplay(totalMm, unitPrefs.isImperialDistance)
                    val summaryMeta = buildList {
                        if (peakPct != null && peakPct > 0) add("Peak $peakPct%")
                        if (totalMm >= 0.2) {
                            val fmtTot = if (unitPrefs.isImperialDistance) "%.2f".format(Locale.US, totalDisp) else "%.1f".format(Locale.US, totalDisp).removeSuffix(".0")
                            add("$fmtTot ${unitPrefs.precipUnit}")
                        }
                    }.joinToString(" · ")

                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (hasChance) "RAIN CHANCE · NEXT 12H" else "RAINFALL · NEXT 12H",
                            style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 0.8.sp),
                            color = t.inkDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (summaryMeta.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            Text(summaryMeta, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = Color(0xFF588DFF), maxLines = 1, softWrap = false)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth().height(58.dp), verticalAlignment = Alignment.Bottom) {
                        Column(
                            Modifier.width(34.dp).fillMaxHeight().padding(end = 6.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text(if (hasChance) "100%" else maxMmLabel, style = WcType.bodySm.copy(fontSize = 10.sp), color = t.inkDim, maxLines = 1)
                            Text(if (hasChance) "0%" else "0", style = WcType.bodySm.copy(fontSize = 10.sp), color = t.inkDim, maxLines = 1)
                        }
                        Row(
                            Modifier.weight(1f).fillMaxHeight(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            next12.forEachIndexed { idx, h ->
                                val frac = if (hasChance) {
                                    val raw = ((h.rainChance ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
                                    if (idx == 0 && raining == false && levels.getOrNull(0) == 0) 0f else raw
                                } else {
                                    (h.rainMm / maxMm).toFloat().coerceIn(0f, 1f)
                                }
                                val barCol = when {
                                    frac >= 0.7f -> Color(0xFF2155DB)
                                    frac >= 0.35f -> Color(0xFF588DFF)
                                    else -> Color(0xFF93C5FD)
                                }
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(t.sunken.copy(alpha = 0.55f)),
                                    contentAlignment = Alignment.BottomCenter,
                                ) {
                                    if (frac > 0.02f) {
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .fillMaxHeight(frac.coerceAtLeast(0.14f))
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(barCol),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().padding(start = 34.dp)) {
                        listOf(0, 3, 6, 9).forEach { i ->
                            val label = next12.getOrNull(i)?.let { if (i == 0) "Now" else Wx.hourLabel(it.time, homeTimeZone, unitPrefs.use12HourClock) }.orEmpty()
                            Text(
                                label,
                                style = WcType.bodySm.copy(fontSize = 11.sp),
                                color = t.inkDim,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(icon: ImageVector, text: String) {
    val t = LocalWc.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = t.ink, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = WcType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp), color = t.ink)
    }
}

/* -------------------------------------------------------------------------- */
/* EXPRESSIVE WEATHER METRIC TILES                                            */
/* -------------------------------------------------------------------------- */

@Composable
private fun PrecipitationTile(rainMm: Double?, chancePct: Double?, raining: Boolean?, modifier: Modifier) {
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

@Composable
private fun WindCircleTile(
    speed: Double?,
    dir: String?,
    bearing: Double?,
    gust: Double?,
    homeLat: Double?,
    homeLon: Double?,
    modifier: Modifier,
) {
    val t = LocalWc.current
    val deviceAzimuth = rememberDeviceCompassAzimuth(latitude = homeLat, longitude = homeLon)
    val arrowAngle = rememberContinuousAngle(CompassMath.windFlowAngle(bearing, deviceAzimuth?.toDouble()))
    val northAngle = rememberContinuousAngle(CompassMath.relativeArrowAngle(0.0, deviceAzimuth?.toDouble()))
    val dirLabel = dir ?: bearing?.let { Wx.cardinal(it) }

    Box(modifier.clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape), contentAlignment = Alignment.Center) {
        // Large directional compass pointer shape + live rotating compass rim ticks
        Canvas(Modifier.fillMaxSize()) {
            val outerR = size.minDimension / 2f
            if (deviceAzimuth != null) {
                val rimR = outerR - 6.dp.toPx()
                rotate(northAngle, pivot = center) {
                    for (deg in 0 until 360 step 30) {
                        if (deg == 0) continue
                        val isCardinal = deg % 90 == 0
                        val tickLen = if (isCardinal) 5.5.dp.toPx() else 3.dp.toPx()
                        val rad = Math.toRadians((deg - 90).toDouble())
                        val ux = cos(rad).toFloat()
                        val uy = sin(rad).toFloat()
                        drawLine(
                            color = t.inkDim.copy(alpha = if (isCardinal) 0.42f else 0.20f),
                            start = Offset(center.x + ux * (rimR - tickLen), center.y + uy * (rimR - tickLen)),
                            end = Offset(center.x + ux * rimR, center.y + uy * rimR),
                            strokeWidth = if (isCardinal) 1.6.dp.toPx() else 1.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                    // Subtle sky-blue North triangle pointer at the top of the rotated compass ring
                    val tipY = center.y - rimR + 0.5.dp.toPx()
                    val baseY = tipY + 6.dp.toPx()
                    val halfW = 3.5.dp.toPx()
                    val northPip = Path().apply {
                        moveTo(center.x, tipY)
                        lineTo(center.x + halfW, baseY)
                        lineTo(center.x - halfW, baseY)
                        close()
                    }
                    drawPath(northPip, color = Color(0xFF1684C4))
                }
            }

            rotate(arrowAngle, pivot = center) {
                val r = (size.minDimension - 36.dp.toPx()).coerceAtLeast(24f) * 0.44f
                val p = Path().apply {
                    moveTo(center.x, center.y - r)
                    quadraticTo(center.x + r * 0.85f, center.y + r * 0.45f, center.x + r * 0.52f, center.y + r * 0.72f)
                    quadraticTo(center.x, center.y + r * 0.48f, center.x - r * 0.52f, center.y + r * 0.72f)
                    quadraticTo(center.x - r * 0.85f, center.y + r * 0.45f, center.x, center.y - r)
                    close()
                }
                drawPath(p, color = t.sunken)
            }
        }
        val unitPrefs = LocalUnitPrefs.current
        BoxWithConstraints(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
            val tight = maxWidth < 160.dp
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Air, null, tint = Color(0xFF1684C4), modifier = Modifier.size(15.dp)); Spacer(Modifier.width(4.dp))
                    Text("Wind", style = WcType.bodySm.copy(fontSize = if (tight) 11.5.sp else 13.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1)
                }
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    TweenText(speed?.let { "${com.houseconsole.app.core.HouseUnits.kmhToDisplay(it, unitPrefs.isImperialDistance).roundToInt()}" } ?: "—", WcType.headlineXl.copy(fontSize = if (tight) 28.sp else 36.sp, lineHeight = if (tight) 32.sp else 40.sp, fontWeight = FontWeight.Medium), t.ink)
                    if (speed != null) Text(" ${unitPrefs.windUnit}", style = WcType.bodySm.copy(fontSize = if (tight) 11.sp else 13.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 4.dp))
                }
                Text(
                    listOfNotNull(dirLabel?.let { "From $it" }, gust?.let { "Gust ${com.houseconsole.app.core.HouseUnits.kmhToDisplay(it, unitPrefs.isImperialDistance).roundToInt()}" }).joinToString(" · ").ifEmpty { "—" },
                    style = WcType.bodySm.copy(fontSize = if (tight) 10.5.sp else 12.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SunHorizonTile(sun: Entity?, now: Long, modifier: Modifier) {
    val t = LocalWc.current
    val homeTimeZone = LocalHomeZone.current
    fun at(k: String) = sun?.str(k)?.let { runCatching { ZonedDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
    val rise = at("next_rising")
    val set = at("next_setting")
    val up = rise != null && set != null && set < rise
    val sunrise = if (rise != null && up) rise - 86_400_000 else rise
    val progress = if (up && sunrise != null && set != null && set > sunrise) ((now - sunrise).toFloat() / (set - sunrise)).coerceIn(0f, 1f) else null

    Box(modifier.clip(RoundedCornerShape(26.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(26.dp))) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.WbTwilight, null, tint = Color(0xFFDF840C), modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("Sunrise & sunset", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // Horizon hill & glowing sun dot
            Canvas(Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp)) {
                val w = size.width
                val h = size.height
                val horizonY = h * 0.84f
                val hill = Path().apply {
                    moveTo(0f, horizonY)
                    for (i in 0..40) {
                        val x = i / 40f
                        val y = horizonY - (h * 0.62f) * sin(PI * x).toFloat()
                        lineTo(x * w, y)
                    }
                    lineTo(w, horizonY)
                    close()
                }
                drawPath(hill, color = t.sunken)
                drawLine(t.border, Offset(0f, horizonY), Offset(w, horizonY), strokeWidth = 1.2.dp.toPx())
                progress?.let { p ->
                    val sx = p * w
                    val sy = horizonY - (h * 0.62f) * sin(PI * p).toFloat()
                    drawCircle(Color(0xFFDF840C).copy(alpha = 0.25f), radius = 13.dp.toPx(), center = Offset(sx, sy))
                    drawCircle(Color(0xFFFACC15), radius = 7.dp.toPx(), center = Offset(sx, sy))
                }
            }
            Column(Modifier.fillMaxWidth().background(t.sunken.copy(alpha = 0.65f)).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("☀  ${sunrise?.let { Wx.timeLabel(it, homeTimeZone) } ?: "—"}", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text("☾  ${set?.let { Wx.timeLabel(it, homeTimeZone) } ?: "—"}", style = WcType.bodySm, color = t.inkMuted)
            }
        }
    }
}

@Composable
private fun UvScallopTile(uv: Double?, modifier: Modifier) {
    val t = LocalWc.current
    val (word, col) = Wx.uv(uv)
    val shape = remember { ScallopShape(lobes = 12, depth = 0.055f) }
    val activeIdx = when {
        uv == null -> -1
        uv < 3 -> 0
        uv < 6 -> 1
        uv < 8 -> 2
        uv < 11 -> 3
        else -> 4
    }
    val uvDots = listOf(Color(0xFF13A46D), Color(0xFFEAB308), Color(0xFFF97316), Color(0xFFD93832), Color(0xFF6C5CE0))

    Box(modifier.clip(shape).background(t.surface).border(1.dp, t.border, shape), contentAlignment = Alignment.Center) {
        // Curved arc of 5 UV level dots along the bottom (matching Pixel Weather)
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension * 0.36f
            val angles = listOf(140.0, 115.0, 90.0, 65.0, 40.0)
            angles.forEachIndexed { idx, deg ->
                val rad = Math.toRadians(deg)
                val cx = center.x + r * cos(rad).toFloat()
                val cy = center.y + r * sin(rad).toFloat()
                val isAct = idx == activeIdx
                drawCircle(
                    color = uvDots[idx].copy(alpha = if (isAct) 1f else 0.25f),
                    radius = if (isAct) 6.dp.toPx() else 4.dp.toPx(),
                    center = Offset(cx, cy),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.WbSunny, null, tint = Color(0xFFF97316), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("UV index", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            }
            TweenText(uv?.let { "${it.roundToInt()}" } ?: "—", WcType.headlineXl.copy(fontSize = 42.sp, lineHeight = 46.sp, fontWeight = FontWeight.Medium), t.ink)
            Text(word, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = col, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AirQualityTile(aqi: Double?, modifier: Modifier) {
    val t = LocalWc.current
    val (word, col) = Wx.aqi(aqi)
    val frac = ((aqi ?: 0.0) / 200.0).toFloat().coerceIn(0.03f, 0.97f)
    val segments = listOf(Color(0xFF13A46D), Color(0xFFEAB308), Color(0xFFF97316), Color(0xFFD93832), Color(0xFF881337))

    Box(modifier.clip(RoundedCornerShape(26.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(26.dp)).padding(16.dp)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Air, null, tint = Color(0xFF13A46D), modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("Air quality", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1)
            }
            Column {
                TweenText(aqi?.let { "${it.roundToInt()}" } ?: "—", WcType.headlineLg.copy(fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Medium), t.ink)
                Spacer(Modifier.height(10.dp))
                Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                    val segW = size.width / segments.size
                    val barH = 5.dp.toPx()
                    val cy = size.height / 2f
                    segments.forEachIndexed { idx, c ->
                        drawRoundRect(
                            color = c,
                            topLeft = Offset(idx * segW + 1.dp.toPx(), cy - barH / 2f),
                            size = Size(segW - 2.dp.toPx(), barH),
                            cornerRadius = CornerRadius(barH / 2f, barH / 2f),
                        )
                    }
                    if (aqi != null) {
                        val dx = frac * size.width
                        drawCircle(t.surface, radius = 7.dp.toPx(), center = Offset(dx, cy))
                        drawCircle(col, radius = 5.dp.toPx(), center = Offset(dx, cy))
                    }
                }
            }
            Text(
                if (aqi == null) "No AQI data" else "$word air quality",
                style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                color = col,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun VisibilityCircleTile(visKm: Double?, modifier: Modifier) {
    val t = LocalWc.current
    val unitPrefs = LocalUnitPrefs.current
    val innerShape = remember { ScallopShape(lobes = 16, depth = 0.035f) }
    BoxWithConstraints(modifier.clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape).padding(10.dp), contentAlignment = Alignment.Center) {
        val tight = maxWidth < 165.dp
        Box(Modifier.fillMaxSize().clip(innerShape).background(t.sunken), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Visibility, null, tint = t.inkMuted, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp))
                    Text("Visibility", style = WcType.bodySm.copy(fontSize = if (tight) 11.5.sp else 13.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1)
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    TweenText(visKm?.let { "${com.houseconsole.app.core.HouseUnits.kmToDisplay(it, unitPrefs.isImperialDistance).roundToInt()}" } ?: "—", WcType.headlineXl.copy(fontSize = if (tight) 28.sp else 36.sp, lineHeight = if (tight) 32.sp else 40.sp, fontWeight = FontWeight.Medium), t.ink)
                    if (visKm != null) Text(" ${unitPrefs.distanceUnit}", style = WcType.body.copy(fontSize = if (tight) 12.sp else 15.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun HumidityWaveTile(rh: Double?, dewC: Double?, modifier: Modifier) {
    val t = LocalWc.current
    val unitPrefs = LocalUnitPrefs.current
    val fillFrac = ((rh ?: 0.0) / 100.0).toFloat().coerceIn(0.18f, 0.78f)
    Box(modifier.clip(RoundedCornerShape(26.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(26.dp))) {
        // Wavy liquid water-level background (matching Pixel Weather)
        Canvas(Modifier.fillMaxSize()) {
            val topY = size.height * (1f - fillFrac)
            val amp = 4.dp.toPx()
            val wave = Path().apply {
                moveTo(0f, topY)
                val steps = 36
                for (i in 0..steps) {
                    val x = (i.toFloat() / steps) * size.width
                    val y = topY + amp * sin(i.toDouble() / steps * 6.0 * PI).toFloat()
                    lineTo(x, y)
                }
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(wave, color = Color(0xFF06B6D4).copy(alpha = if (t.dark) 0.16f else 0.12f))
        }
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.WaterDrop, null, tint = Color(0xFF06B6D4), modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("Humidity", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            }
            TweenText(rh?.let { "${it.roundToInt()}%" } ?: "—", WcType.headlineXl.copy(fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Medium), t.ink)
            if (dewC != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(30.dp).clip(CircleShape).background(Color(0xFF06B6D4).copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(dewC, unitPrefs, decimals = 0, includeUnit = false), style = WcType.bodySm.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp), color = t.ink)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("Dew point", style = WcType.bodySm, color = t.inkMuted)
                }
            } else {
                Text(Wx.humidity(rh), style = WcType.bodySm, color = t.inkMuted)
            }
        }
    }
}

@Composable
private fun PressureGaugeTile(hpa: Double?, modifier: Modifier) {
    val t = LocalWc.current
    val unitPrefs = LocalUnitPrefs.current
    val frac = (((hpa ?: 1013.0) - 980.0) / 60.0).toFloat().coerceIn(0.05f, 0.95f)
    val formatted = hpa?.let {
        if (unitPrefs.isImperialDistance) String.format(Locale.US, "%.2f", it * 0.02952998)
        else NumberFormat.getIntegerInstance(Locale.US).format(it.roundToInt())
    } ?: "—"

    BoxWithConstraints(modifier.clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape), contentAlignment = Alignment.Center) {
        val tight = maxWidth < 165.dp
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            val stroke = 6.dp.toPx(); val inset = stroke / 2f; val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(t.sunken, 135f, 270f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(t.ink.copy(alpha = 0.72f), 135f, 270f * frac, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Compress, null, tint = t.inkMuted, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp))
                Text("Pressure", style = WcType.bodySm.copy(fontSize = if (tight) 11.5.sp else 13.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1)
            }
            Spacer(Modifier.height(2.dp))
            TweenText(formatted, WcType.headlineLg.copy(fontSize = if (tight) 24.sp else 30.sp, fontWeight = FontWeight.Medium), t.ink)
            Text(unitPrefs.pressureUnit, style = WcType.bodySm.copy(fontSize = if (tight) 11.sp else 13.sp), color = t.inkMuted, maxLines = 1)
        }
    }
}

@Composable
fun ThermalAdviceCard(
    advice: ThermalAdvice,
    onRun: (List<Triple<String, String, JsonObject>>) -> Unit = {},
) {
    val t = LocalWc.current
    val accentCol = when (advice.mode) {
        "cool" -> Color(0xFF1684C4)
        "heat" -> Color(0xFFF97316)
        "active" -> Color(0xFF13A46D)
        else -> t.inkMuted
    }
    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(accentCol.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(advice.icon, accentCol, Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        advice.title,
                        style = WcType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp),
                        color = t.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(accentCol.copy(alpha = 0.16f)).padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        Text(advice.badge, style = WcType.label.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp), color = accentCol, maxLines = 1, softWrap = false)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(advice.detail, style = WcType.bodySm.copy(fontSize = 13.sp), color = t.inkMuted)
            }
        }
        if (advice.actionable && advice.run.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(accentCol.copy(alpha = if (t.dark) 0.22f else 0.14f))
                    .clickable { onRun(advice.run) }
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (advice.mode == "cool") "Start pre-cooling now" else "Start pre-heating now",
                    style = WcType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp),
                    color = accentCol,
                )
            }
        }
    }
}

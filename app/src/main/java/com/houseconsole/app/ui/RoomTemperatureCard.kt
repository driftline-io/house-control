package com.houseconsole.app.ui

import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

@Composable
fun RoomTemperatureCard(areaId: String, entities: Map<String, Entity>, history: suspend (List<String>, Long, Long) -> Map<String, List<JsonObject>>, thermal: JsonObject?, modifier: Modifier = Modifier) {
    val t = LocalWc.current
    val room = (thermal?.get("rooms") as? JsonObject)?.get(areaId) as? JsonObject ?: return
    fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
    val tempObj = room["temp"] as? JsonObject
    val tempId = tempObj?.s("entity") ?: return
    val attr = tempObj.s("attr")
    val climateId = room.s("climate")
    val climateEntity = climateId?.let { entities[it] }
    fun tempOf(e: Entity?) = e?.let { if (attr != null) it.double(attr) else it.state.toDoubleOrNull() }
    val now = tempOf(entities[tempId])
    val outside = entities["sensor.bom_weather_temperature"]?.state?.toDoubleOrNull()
        ?: com.houseconsole.app.core.EntityResolver.weather(com.houseconsole.app.core.Endpoints.currentConfig(), entities)?.double("temperature")
    data class P(val t: Long, val temp: Double?, val out: Double?, val on: Boolean)
    var pts by remember(areaId) { mutableStateOf<List<P>>(emptyList()) }
    var historyError by remember(areaId) { mutableStateOf<String?>(null) }
    LaunchedEffect(areaId) {
        while (true) {
            try {
                val end = System.currentTimeMillis(); val start = end - 24 * 3_600_000L
                val ids = listOfNotNull(tempId, climateId, "sensor.bom_weather_temperature").distinct()
                val h = history(ids, start, end)
                fun series(id: String) = h[id].orEmpty().let { list -> var last: JsonObject? = null; list.map { o -> (o["a"] as? JsonObject)?.let { last = it }; Triple(((o["lu"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) * 1000, o.s("s"), last) } }.sortedBy { it.first }
                val temps = series(tempId); val clim = if (climateId == tempId) temps else series(climateId ?: ""); val out = series("sensor.bom_weather_temperature")
                fun <T> at(l: List<Triple<Double, String?, JsonObject?>>, ms: Long, f: (Triple<Double, String?, JsonObject?>) -> T?): T? = l.lastOrNull { it.first <= ms }?.let(f)
                pts = (0..144).map { i ->
                    val ms = start + i * 600_000L
                    P(ms, at(temps, ms) { if (attr != null) ((it.third?.get(attr)) as? JsonPrimitive)?.doubleOrNull else it.second?.toDoubleOrNull() },
                        at(out, ms) { it.second?.toDoubleOrNull() },
                        at(clim, ms) { val kind = room.s("kind"); if (kind == "underfloor") (it.third?.get("hvac_action") as? JsonPrimitive)?.content == "heating" else it.second !in setOf("off", "fan_only", "unavailable", "unknown", null) } ?: false)
                }
                historyError = null
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                android.util.Log.w("RoomTempCard", "History load failed for $areaId: ${t.message}", t)
                historyError = t.message?.take(80)
            }
            delay(10 * 60_000)
        }
    }

    val hvacAction = climateEntity?.str("hvac_action")?.lowercase()
    val hvacState = climateEntity?.state?.lowercase()
    val isCooling = hvacAction == "cooling" || (hvacAction == null && hvacState == "cool")
    val isHeating = hvacAction == "heating" || (hvacAction == null && hvacState == "heat")
    val targetTemp = climateEntity?.double("temperature")

    val coolBlue = Color(0xFF1684C4)
    val warmOrange = Color(0xFFF97316)
    val hotCoral = Color(0xFFD93832)
    val statusLabel: String
    val statusColor: Color
    when {
        isCooling -> { statusLabel = "Cooling"; statusColor = coolBlue }
        isHeating -> { statusLabel = "Heating"; statusColor = WcTokens.Amber }
        now == null -> { statusLabel = "—"; statusColor = t.inkMuted }
        now < 19.0 -> { statusLabel = "Cool"; statusColor = coolBlue }
        now <= 24.5 -> { statusLabel = "Comfortable"; statusColor = t.accent2 }
        now < 27.5 -> { statusLabel = "Warm"; statusColor = WcTokens.Amber }
        else -> { statusLabel = "Hot"; statusColor = hotCoral }
    }

    // 2-hour trend from history (12 buckets of 10 min)
    val delta2h = remember(pts, now) {
        val current = now ?: pts.lastOrNull { it.temp != null }?.temp
        val twoHoursAgo = pts.getOrNull((pts.size - 13).coerceAtLeast(0))?.temp
            ?: pts.dropLast(1).lastOrNull { it.temp != null }?.temp
        if (current != null && twoHoursAgo != null) current - twoHoursAgo else null
    }

    // Plain-English actionable takeaway
    val takeaway = remember(now, outside, isCooling, isHeating, targetTemp) {
        val parts = mutableListOf<String>()
        if (isCooling) {
            parts += if (targetTemp != null) "Cooling toward ${Math.round(targetTemp)}°" else "AC cooling"
        } else if (isHeating) {
            parts += if (targetTemp != null) "Heating toward ${Math.round(targetTemp)}°" else "Heating active"
        }
        if (now != null && outside != null) {
            val diff = now - outside
            val absDiff = Math.round(kotlin.math.abs(diff))
            val outRounded = Math.round(outside)
            when {
                absDiff == 0L -> parts += "Same as outside ($outRounded°)"
                diff > 0 -> {
                    val base = "${absDiff}° warmer than outside ($outRounded°)"
                    parts += if (!isCooling && now >= 25.0 && diff >= 1.5) "$base — open windows to cool" else base
                }
                else -> {
                    val base = "${absDiff}° cooler than outside ($outRounded°)"
                    parts += if (!isCooling && now >= 25.0 && diff <= -1.5) "$base — keep blinds closed" else base
                }
            }
        } else if (outside != null) {
            parts += "Outside ${Math.round(outside)}°"
        }
        parts.joinToString(" · ")
    }

    val roomTemps = remember(pts) { pts.mapNotNull { it.temp } }
    val minRoom = roomTemps.minOrNull()
    val maxRoom = roomTemps.maxOrNull()
    val acMinutes = remember(pts) { pts.count { it.on } * 10 }
    val acDurationText = when {
        acMinutes <= 0 -> "Off"
        acMinutes < 60 -> "${acMinutes}m"
        else -> {
            val hrs = acMinutes / 60.0
            "${Math.round(hrs * 10) / 10.0}h"
        }
    }
    val factItems = (room["fact_items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    val showLearnedFact = room.s("status") == "ready" || room.s("physical") != "false"
    val primaryFact = if (showLearnedFact) {
        factItems.firstOrNull { (it.s("label") ?: "").contains("AC", ignoreCase = true) }
            ?: factItems.lastOrNull()
    } else null

    WcCard(modifier, padding = 20.dp) {
        // Header: tinted icon badge + title + status pill
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(statusColor.copy(alpha = if (t.dark) 0.18f else 0.13f)),
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon("home-thermometer-outline", statusColor, Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text("Room temperature", style = WcType.headlineSm.copy(fontSize = 16.sp), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (statusLabel != "—") {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(statusColor.copy(alpha = if (t.dark) 0.20f else 0.13f))
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                ) {
                    Text(statusLabel, style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 0.02.em), color = statusColor, maxLines = 1, softWrap = false)
                }
            }
        }

        // Hero temperature + 2h trend pill
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TweenText(
                now?.let { "${Math.round(it * 10) / 10.0}°" } ?: "—",
                WcType.headlineLg.copy(fontWeight = FontWeight.Bold, fontSize = 38.sp),
                t.ink,
            )
            if (delta2h != null) {
                Spacer(Modifier.width(10.dp))
                val absD = kotlin.math.abs(delta2h)
                val (trendText, trendColor) = when {
                    absD < 0.3 -> "Steady" to t.inkMuted
                    delta2h > 0 -> "↑ +${Math.round(absD * 10) / 10.0}° / 2h" to if ((now ?: 22.0) >= 24.5) hotCoral else warmOrange
                    else -> "↓ −${Math.round(absD * 10) / 10.0}° / 2h" to coolBlue
                }
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(t.sunken).padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(trendText, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = trendColor, maxLines = 1, softWrap = false)
                }
            }
        }

        // Clear takeaway line
        if (takeaway.isNotEmpty()) {
            Text(
                takeaway,
                style = WcType.bodySm.copy(fontSize = 13.sp),
                color = t.inkMuted,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        // 24h chart with inline legend, merged AC bands, area gradient & aligned axis
        if (pts.any { it.temp != null || it.out != null }) {
            val vals = pts.flatMap { listOfNotNull(it.temp, it.out) }
            val lo = (vals.minOrNull() ?: 18.0).let { Math.floor(it - 1) }
            val hi = (vals.maxOrNull() ?: 26.0).let { Math.ceil(it + 1) }.coerceAtLeast(lo + 2.0)
            val shade = coolBlue.copy(alpha = if (t.dark) 0.16f else 0.15f)
            val outsideColor = t.inkDim.copy(alpha = if (t.dark) 0.75f else 0.65f)

            // Compact inline legend
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(warmOrange))
                    Text("Room", style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = t.inkMuted)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.width(12.dp).height(2.dp).clip(RoundedCornerShape(1.dp)).background(outsideColor))
                    Text("Outside", style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = t.inkMuted)
                }
                if (acMinutes > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.size(9.dp).clip(RoundedCornerShape(3.dp)).background(coolBlue.copy(alpha = 0.35f)))
                        Text("AC on", style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = t.inkMuted)
                    }
                }
            }

            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.height(104.dp).width(32.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    listOf(hi, (hi + lo) / 2.0, lo).forEach {
                        Text("${Math.round(it)}°", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
                    }
                }
                Canvas(Modifier.weight(1f).height(104.dp)) {
                    val padY = 6.dp.toPx()
                    val padRight = 5.dp.toPx()
                    val plotW = (size.width - padRight).coerceAtLeast(1f)
                    val plotH = (size.height - padY * 2).coerceAtLeast(1f)
                    val n = (pts.size - 1).coerceAtLeast(1)
                    val x = { i: Int -> plotW * i / n }
                    val y = { v: Double -> padY + (plotH * (1.0 - (v - lo) / (hi - lo))).toFloat().coerceIn(0f, plotH) }

                    // Horizontal dashed gridlines
                    for (k in 0..2) {
                        val yy = padY + plotH * k / 2f
                        drawLine(t.border, Offset(0f, yy), Offset(plotW, yy), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 8f)))
                    }

                    // Merge contiguous AC-on runs into single clean rounded bands (no vertical striping!)
                    var runStart = -1
                    for (i in pts.indices) {
                        if (pts[i].on && runStart == -1) runStart = i
                        val isEnd = runStart != -1 && (!pts[i].on || i == pts.lastIndex)
                        if (isEnd) {
                            val endIdx = if (pts[i].on) i else i - 1
                            val left = x(runStart)
                            val right = x((endIdx + 1).coerceAtMost(n))
                            drawRoundRect(
                                color = shade,
                                topLeft = Offset(left, padY),
                                size = Size((right - left).coerceAtLeast(2f), plotH),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                            )
                            runStart = -1
                        }
                    }

                    // Outside temperature (subtle dashed curve)
                    val outPath = Path()
                    var outStarted = false
                    pts.forEachIndexed { i, p ->
                        p.out?.let { v ->
                            if (!outStarted) { outPath.moveTo(x(i), y(v)); outStarted = true }
                            else outPath.lineTo(x(i), y(v))
                        }
                    }
                    if (outStarted) {
                        drawPath(
                            outPath,
                            outsideColor,
                            style = Stroke(width = 2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))),
                        )
                    }

                    // Room temperature area fill + smooth line + live dot
                    val roomPath = Path()
                    val fillPath = Path()
                    var roomStarted = false
                    var firstX = 0f
                    var lastX = 0f
                    var lastY = 0f
                    pts.forEachIndexed { i, p ->
                        p.temp?.let { v ->
                            val px = x(i); val py = y(v)
                            if (!roomStarted) {
                                roomPath.moveTo(px, py)
                                fillPath.moveTo(px, padY + plotH)
                                fillPath.lineTo(px, py)
                                firstX = px
                                roomStarted = true
                            } else {
                                roomPath.lineTo(px, py)
                                fillPath.lineTo(px, py)
                            }
                            lastX = px; lastY = py
                        }
                    }
                    if (roomStarted) {
                        fillPath.lineTo(lastX, padY + plotH)
                        fillPath.close()
                        drawPath(
                            fillPath,
                            Brush.verticalGradient(
                                colors = listOf(warmOrange.copy(alpha = if (t.dark) 0.22f else 0.16f), Color.Transparent),
                                startY = padY,
                                endY = padY + plotH,
                            ),
                        )
                        drawPath(roomPath, warmOrange, style = Stroke(width = 5.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        // Live "Now" endpoint indicator
                        drawCircle(warmOrange.copy(alpha = 0.22f), radius = 8.dp.toPx(), center = Offset(lastX, lastY))
                        drawCircle(warmOrange, radius = 4.dp.toPx(), center = Offset(lastX, lastY))
                        drawCircle(t.surface, radius = 1.8.dp.toPx(), center = Offset(lastX, lastY))
                    }
                }
            }

            // Properly aligned X-axis across 100% of the chart width
            Row(
                Modifier.fillMaxWidth().padding(start = 32.dp, end = 4.dp, top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                listOf("24h", "18h", "12h", "6h", "Now").forEach { lbl ->
                    val isNow = lbl == "Now"
                    Text(
                        lbl,
                        style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = if (isNow) FontWeight.SemiBold else FontWeight.Normal),
                        color = if (isNow) t.ink else t.inkDim,
                    )
                }
            }
        }

        // Scannable Bento summary tiles
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            @Composable
            fun StatTile(label: String, value: String, accent: Color = t.ink, modifier: Modifier = Modifier) {
                Column(
                    modifier.clip(RoundedCornerShape(16.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(label, style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(2.dp))
                    Text(value, style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (minRoom != null && maxRoom != null) {
                StatTile("24H RANGE", "${Math.round(minRoom)}° – ${Math.round(maxRoom)}°", t.ink, Modifier.weight(1f))
            }
            StatTile("AC (24H)", acDurationText, if (acMinutes > 0) coolBlue else t.inkMuted, Modifier.weight(1f))
            if (primaryFact != null) {
                val lbl = (primaryFact.s("label") ?: "Rate").uppercase()
                val valStr = primaryFact.s("value") ?: "—"
                StatTile(lbl, valStr, t.ink, Modifier.weight(1f))
            }
        }

        if (room.s("status") != "ready") {
            val days = (room["days"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            val msg = when { room.s("physical") == "false" -> "Still calibrating thermal model — more passive & AC data needed"; days < 7 -> "Still learning (${days.toInt()} of 7 days)"
                ((room["hours_on"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) < 5 -> "Still learning: needs more time with the AC running"
                ((room["hours_off"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) < 10 -> "Still learning: needs more time with the AC off"; else -> "Still learning" }
            Text(msg, style = WcType.bodySm, color = t.inkMuted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
}

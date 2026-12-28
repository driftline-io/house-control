package com.houseconsole.app.core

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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ui.LocalWc
import com.houseconsole.app.ui.WcCard
import com.houseconsole.app.ui.WcType
import com.houseconsole.core.ha.CoreReliabilityAndRules
import com.houseconsole.core.ha.CoreReliabilityAndRules.WeatherConfidenceLevel
import com.houseconsole.core.ha.CoreReliabilityAndRules.WeatherDayConfidence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Opt-in Open-Meteo multi-model & 40-member ensemble weather confidence client.
 * Disabled by default (`AppConfig.weatherEnsembleEnabled = false`). Strictly HTTPS.
 */
object WeatherEnsembleClient {
    private const val CACHE_TTL_MS = 30 * 60_000L
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var cacheKey: String = ""
    @Volatile private var cacheAtMs: Long = 0L
    @Volatile private var cachedDays: List<WeatherDayConfidence> = emptyList()

    fun buildUrls(lat: Double, lon: Double): Pair<String, String> {
        val latStr = "%.4f".format(Locale.US, lat)
        val lonStr = "%.4f".format(Locale.US, lon)
        val detUrl = "https://api.open-meteo.com/v1/forecast?latitude=$latStr&longitude=$lonStr&daily=temperature_2m_max&models=icon_seamless,gfs_seamless,ecmwf_ifs025&forecast_days=5&timezone=auto"
        val ensUrl = "https://ensemble-api.open-meteo.com/v1/ensemble?latitude=$latStr&longitude=$lonStr&daily=temperature_2m_max,precipitation_sum&models=icon_seamless&forecast_days=5&timezone=auto"
        return detUrl to ensUrl
    }

    internal fun parseConfidence(detBody: String?, ensBody: String?): List<WeatherDayConfidence> {
        val detDaily = detBody?.let { runCatching { json.parseToJsonElement(it).jsonObject["daily"] as? JsonObject }.getOrNull() }
        val ensDaily = ensBody?.let { runCatching { json.parseToJsonElement(it).jsonObject["daily"] as? JsonObject }.getOrNull() }
        val dates = ((detDaily?.get("time") ?: ensDaily?.get("time")) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }
            .orEmpty()
        if (dates.isEmpty()) return emptyList()

        val detTempKeys = detDaily?.keys?.filter { it.startsWith("temperature_2m_max") }.orEmpty()
        val ensTempKeys = ensDaily?.keys?.filter { it.startsWith("temperature_2m_max_member") }.orEmpty()
        val ensPrecipKeys = ensDaily?.keys?.filter { it.startsWith("precipitation_sum_member") }.orEmpty()

        return dates.mapIndexed { idx, iso ->
            val detVals = detTempKeys.mapNotNull { k -> (detDaily?.get(k) as? JsonArray)?.getOrNull(idx)?.let { (it as? JsonPrimitive)?.doubleOrNull } }
            val ensTemps = ensTempKeys.mapNotNull { k -> (ensDaily?.get(k) as? JsonArray)?.getOrNull(idx)?.let { (it as? JsonPrimitive)?.doubleOrNull } }
            val ensPrec = ensPrecipKeys.mapNotNull { k -> (ensDaily?.get(k) as? JsonArray)?.getOrNull(idx)?.let { (it as? JsonPrimitive)?.doubleOrNull } }
            CoreReliabilityAndRules.computeEnsembleConfidence(
                dateIso = iso,
                deterministicMaxTemps = detVals,
                ensembleMaxTemps = ensTemps,
                ensemblePrecipMm = ensPrec,
            )
        }
    }

    fun cachedConfidence(): List<WeatherDayConfidence> =
        if (System.currentTimeMillis() - cacheAtMs < CACHE_TTL_MS) cachedDays else emptyList()

    fun clearCache() {
        cacheKey = ""
        cacheAtMs = 0L
        cachedDays = emptyList()
    }

    suspend fun fetchIfEnabled(
        http: OkHttpClient,
        enabled: Boolean,
        lat: Double?,
        lon: Double?,
    ): List<WeatherDayConfidence> {
        if (!enabled) { clearCache(); return emptyList() }
        if (lat == null || lon == null || !lat.isFinite() || !lon.isFinite()) return emptyList()
        val key = "%.3f,%.3f".format(Locale.US, lat, lon)
        val now = System.currentTimeMillis()
        if (key == cacheKey && now - cacheAtMs < CACHE_TTL_MS && cachedDays.isNotEmpty()) return cachedDays
        val (detUrl, ensUrl) = buildUrls(lat, lon)
        val safeHttp = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
        return withContext(Dispatchers.IO) {
            val detBody = runCatching { safeHttp.newCall(Request.Builder().url(detUrl).build()).execute().use { if (it.isSuccessful) it.body.string() else null } }.getOrNull()
            val ensBody = runCatching { safeHttp.newCall(Request.Builder().url(ensUrl).build()).execute().use { if (it.isSuccessful) it.body.string() else null } }.getOrNull()
            val parsed = parseConfidence(detBody, ensBody)
            if (parsed.isNotEmpty()) { cacheKey = key; cacheAtMs = now; cachedDays = parsed }
            parsed
        }
    }
}

/** Compact Forecast Confidence & Multi-Model Spread card for the dedicated Weather Space. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeatherEnsembleConfidenceCard(
    enabled: Boolean,
    lat: Double?,
    lon: Double?,
    http: OkHttpClient,
    onToggleEnabled: (Boolean) -> Unit,
    onConfidenceUpdated: ((WeatherDayConfidence?) -> Unit)? = null,
    canToggle: Boolean = true,
) {
    val t = LocalWc.current
    var days by remember { mutableStateOf(WeatherEnsembleClient.cachedConfidence()) }
    var loading by remember { mutableStateOf(false) }
    var fetchFailed by remember { mutableStateOf(false) }

    LaunchedEffect(enabled, lat, lon) {
        if (!enabled) { fetchFailed = false; WeatherEnsembleClient.clearCache(); days = emptyList(); onConfidenceUpdated?.invoke(null); return@LaunchedEffect }
        if (lat == null || lon == null) { fetchFailed = false; days = emptyList(); return@LaunchedEffect }
        loading = true
        val res = WeatherEnsembleClient.fetchIfEnabled(http, true, lat, lon)
        days = res
        fetchFailed = res.isEmpty()
        onConfidenceUpdated?.invoke(res.firstOrNull())
        loading = false
    }

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Forecast Confidence (Multi-Model)", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(
                    when {
                        !enabled -> "Optional Open-Meteo ensemble spread & real rain odds"
                        loading -> "Checking ICON, GFS, ECMWF & ensemble spread…"
                        days.isNotEmpty() -> days.first().modelSummary
                        lat == null || lon == null -> "Waiting for home coordinates"
                        fetchFailed -> "Unable to fetch forecast confidence"
                        else -> "Waiting for forecast data"
                    },
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = if (fetchFailed) t.alert else t.inkMuted,
                )
            }
            if (canToggle) Switch(checked = enabled, onCheckedChange = onToggleEnabled)
        }
        if (enabled && days.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                days.take(5).forEach { d ->
                    val col = when (d.confidence) {
                        WeatherConfidenceLevel.HIGH -> Color(0xFF16A34A)
                        WeatherConfidenceLevel.MEDIUM -> Color(0xFFF59E0B)
                        WeatherConfidenceLevel.LOW -> t.alert
                    }
                    Column(
                        Modifier.clip(RoundedCornerShape(12.dp)).background(col.copy(alpha = if (t.dark) 0.16f else 0.10f))
                            .border(1.dp, col.copy(alpha = 0.35f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Text(d.dateIso.takeLast(5), style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.ink)
                        Text(d.confidence.label, style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = col)
                        d.tempMaxSpreadC?.let { sp ->
                            Text("±${"%.1f".format(Locale.US, sp / 2.0)}°", style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
                        }
                        d.rainProbPct?.let { rp ->
                            Text("Rain $rp%", style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim)
                        }
                    }
                }
            }
            if (CoreReliabilityAndRules.shouldSoftenAutomation(days.firstOrNull())) {
                Spacer(Modifier.height(8.dp))
                Text("Wide model spread today — softening aggressive pre-cool/pre-heat hints.", style = WcType.label, color = t.alert)
            }
        }
    }
}

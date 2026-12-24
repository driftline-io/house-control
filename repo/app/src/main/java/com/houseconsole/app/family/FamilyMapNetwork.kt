package com.houseconsole.app.family

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Collections
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Privacy-respecting public map helpers (only coordinates — never names or tokens):
 *  - OSRM driving ETA & road distance home (`/route/v1/driving/`)
 *  - OSRM map matching (`/match/v1/driving/`) with automatic off-road fallback
 *  - OSM Nominatim reverse geocoding & place search (cached by grid cell + politely throttled)
 */
class FamilyMapNetwork(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val ua = "HouseConsole-FamilyLocator/1.0 (Home Assistant Family Locator)"

    private fun <K, V> lruCache(maxEntries: Int): MutableMap<K, V> = Collections.synchronizedMap(
        object : LinkedHashMap<K, V>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxEntries
        },
    )

    private val etaCache = lruCache<String, Pair<Long, RoadEta>>(256)
    private val geoCache = lruCache<String, String>(512)
    private val matchCache = lruCache<String, List<Pair<Double, Double>>>(128)
    private val nominatimMutex = Mutex()
    private var lastNominatimMs = 0L

    /** Real driving time & distance home via OSRM (cached ~200m grid for 3 minutes). */
    suspend fun fetchRoadEtaHome(
        fromLat: Double,
        fromLon: Double,
        homeLat: Double,
        homeLon: Double,
    ): RoadEta? = withContext(Dispatchers.IO) {
        val straightM = FamilyLocatorCore.haversineMeters(fromLat, fromLon, homeLat, homeLon)
        if (straightM < 150.0) return@withContext RoadEta(0.0, 0)
        val key = "${(fromLat * 500).roundToInt()},${(fromLon * 500).roundToInt()}->${(homeLat * 500).roundToInt()},${(homeLon * 500).roundToInt()}"
        val now = System.currentTimeMillis()
        etaCache[key]?.takeIf { now - it.first < 180_000L }?.let { return@withContext it.second }

        val url = String.format(
            Locale.US,
            "https://router.project-osrm.org/route/v1/driving/%.5f,%.5f;%.5f,%.5f?overview=false",
            fromLon, fromLat, homeLon, homeLat,
        )
        runCatching {
            val req = Request.Builder().url(url).header("User-Agent", ua).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body.string()
                val root = json.parseToJsonElement(body).jsonObject
                val route = root["routes"]?.jsonArray?.firstOrNull()?.jsonObject ?: return@use null
                val distKm = (route["distance"] as? JsonPrimitive)?.doubleOrNull?.div(1000.0) ?: return@use null
                val durMin = ((route["duration"] as? JsonPrimitive)?.doubleOrNull?.div(60.0))?.roundToInt()?.coerceAtLeast(1) ?: return@use null
                RoadEta(distKm, durMin).also { etaCache[key] = now to it }
            }
        }.getOrNull()
    }

    /**
     * Snaps a drive's GPS points to real roads via OSRM `/match/v1/driving/`, while automatically
     * preserving off-road trails/shortcuts when road-matching fails or diverges significantly.
     */
    suspend fun snapRouteToRoads(tripId: String, points: List<GpsPoint>): List<Pair<Double, Double>> = withContext(Dispatchers.IO) {
        val rawCoords = points.map { it.lat to it.lon }
        if (points.size < 3) return@withContext rawCoords
        matchCache[tripId]?.let { return@withContext it }

        // Downsample to <= 80 points for OSRM URL limits while keeping endpoints
        val step = (points.size / 80).coerceAtLeast(1)
        val sampled = buildList {
            for (i in points.indices step step) add(points[i])
            if (lastOrNull() != points.last()) add(points.last())
        }
        val coordStr = sampled.joinToString(";") { p -> String.format(Locale.US, "%.5f,%.5f", p.lon, p.lat) }
        val radiiStr = sampled.joinToString(";") { p ->
            ((p.accuracyM ?: 25.0).coerceIn(15.0, 50.0)).roundToInt().toString()
        }
        val url = "https://router.project-osrm.org/match/v1/driving/$coordStr?geometries=geojson&overview=full&radiuses=$radiiStr&gaps=ignore"

        val snapped = runCatching {
            val req = Request.Builder().url(url).header("User-Agent", ua).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val root = json.parseToJsonElement(resp.body.string()).jsonObject
                val matchings = root["matchings"] as? JsonArray ?: return@use null
                if (matchings.isEmpty()) return@use null
                val out = mutableListOf<Pair<Double, Double>>()
                var matchedDist = 0.0
                for (m in matchings) {
                    val mo = m.jsonObject
                    matchedDist += (mo["distance"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
                    val geom = mo["geometry"] as? JsonObject ?: continue
                    val coords = geom["coordinates"] as? JsonArray ?: continue
                    for (c in coords) {
                        val arr = c.jsonArray
                        val lon = arr.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: continue
                        val lat = arr.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: continue
                        out += lat to lon
                    }
                }
                // Off-road awareness: if matched path covers < 55% or > 180% of raw path, keep exact off-road GPS path
                var rawDist = 0.0
                for (i in 1 until sampled.size) {
                    rawDist += FamilyLocatorCore.haversineMeters(sampled[i - 1].lat, sampled[i - 1].lon, sampled[i].lat, sampled[i].lon)
                }
                if (out.size >= 2 && rawDist > 0.0 && matchedDist in (rawDist * 0.55)..(rawDist * 1.85)) {
                    out
                } else {
                    null
                }
            }
        }.getOrNull() ?: rawCoords

        matchCache[tripId] = snapped
        snapped
    }

    /** Reverse geocodes coordinates to a compact street/suburb name (55m grid cache + 1 req/s polite rate limit). */
    suspend fun reverseGeocode(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        val key = "${(lat * 2000).roundToInt()},${(lon * 2000).roundToInt()}"
        geoCache[key]?.let { return@withContext it }

        nominatimMutex.withLock {
            geoCache[key]?.let { return@withContext it }
            val wait = 1050L - (System.currentTimeMillis() - lastNominatimMs)
            if (wait > 0L) kotlinx.coroutines.delay(wait)
            lastNominatimMs = System.currentTimeMillis()

            val url = String.format(
                Locale.US,
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&addressdetails=1&zoom=18&lat=%.5f&lon=%.5f",
                lat, lon,
            )
            runCatching {
                val req = Request.Builder().url(url).header("User-Agent", ua).build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val root = json.parseToJsonElement(resp.body.string()).jsonObject
                    val addr = root["address"] as? JsonObject
                    val road = addr?.str("road") ?: addr?.str("pedestrian") ?: addr?.str("footway")
                    val houseNo = addr?.str("house_number")
                    val suburb = addr?.str("suburb") ?: addr?.str("neighbourhood") ?: addr?.str("town") ?: addr?.str("city")
                    val amenity = root.str("name")?.takeIf { it.isNotBlank() && it != road }
                    val label = when {
                        amenity != null && suburb != null -> "$amenity, $suburb"
                        houseNo != null && road != null && suburb != null -> "$houseNo $road, $suburb"
                        road != null && suburb != null -> "$road, $suburb"
                        road != null -> road
                        suburb != null -> suburb
                        else -> root.str("display_name")?.split(',')?.take(2)?.joinToString(",")?.trim()
                    }?.takeIf { it.isNotBlank() }
                    if (label != null) geoCache[key] = label
                    label
                }
            }.getOrNull()
        }
    }

    /** Searches places by name/address via OSM Nominatim for adding Saved Places. */
    suspend fun searchPlaces(query: String, biasLat: Double? = null, biasLon: Double? = null): List<PlaceSearchResult> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyList()
        nominatimMutex.withLock {
            val wait = 1050L - (System.currentTimeMillis() - lastNominatimMs)
            if (wait > 0L) kotlinx.coroutines.delay(wait)
            lastNominatimMs = System.currentTimeMillis()

            val encoded = URLEncoder.encode(q, "UTF-8")
            val viewbox = if (biasLat != null && biasLon != null) {
                String.format(
                    Locale.US,
                    "&viewbox=%.4f,%.4f,%.4f,%.4f",
                    biasLon - 0.5, biasLat + 0.5, biasLon + 0.5, biasLat - 0.5,
                )
            } else ""
            val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&q=$encoded$viewbox"
            runCatching {
                val req = Request.Builder().url(url).header("User-Agent", ua).build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val arr = json.parseToJsonElement(resp.body.string()).jsonArray
                    arr.mapNotNull { el ->
                        val o = el.jsonObject
                        val lat = o.str("lat")?.toDoubleOrNull() ?: return@mapNotNull null
                        val lon = o.str("lon")?.toDoubleOrNull() ?: return@mapNotNull null
                        val disp = o.str("display_name").orEmpty()
                        val name = o.str("name")?.takeIf { it.isNotBlank() } ?: disp.substringBefore(',').trim()
                        if (name.isBlank()) null else PlaceSearchResult(name, disp, lat, lon)
                    }
                }
            }.getOrDefault(emptyList())
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }
}

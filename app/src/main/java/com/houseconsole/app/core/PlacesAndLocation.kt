package com.houseconsole.app.core

import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * `custom-components/places`-inspired location enrichment (#1–#4):
 *  - #1 Human-readable place labels (zone / place name / suburb / driving state)
 *  - #2 Haversine distance & travel direction (`approaching` / `leaving` / `stationary`) from home
 *  - #3 GPS accuracy jitter filter (ignores moves smaller than accuracy, min 10 m)
 *  - #4 1-tap map links (Google / Apple / OpenStreetMap)
 */
@Serializable
data class PlacesConfig(
    val enabled: Boolean = true,
    /** "google" | "apple" | "osm" */
    val mapProvider: String = PROVIDER_GOOGLE,
    val mapZoom: Int = 17,
    val useGpsAccuracyFilter: Boolean = true,
    val homeLat: Double? = null,
    val homeLon: Double? = null,
) {
    companion object {
        const val PROVIDER_GOOGLE = "google"
        const val PROVIDER_APPLE = "apple"
        const val PROVIDER_OSM = "osm"
    }
}

data class PlaceFix(
    val lat: Double,
    val lon: Double,
    val accuracyMeters: Double = 0.0,
    val zoneName: String = "",
    val placeName: String = "",
    val city: String = "",
    val isDriving: Boolean = false,
)

enum class TravelDirection(val label: String) {
    APPROACHING("heading home"),
    LEAVING("heading away"),
    STATIONARY("stationary"),
}

object PlacesPolicy {
    private const val EARTH_RADIUS_M = 6_371_000.0
    const val MIN_JITTER_THRESHOLD_M = 10.0

    /** #2 Great-circle distance in meters using the Haversine formula. */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_M * c
    }

    /** #3 Returns true when [next] moved far enough beyond GPS accuracy jitter to count as a real move. */
    fun shouldAcceptMove(prev: PlaceFix?, next: PlaceFix, config: PlacesConfig): Boolean {
        if (prev == null || !config.useGpsAccuracyFilter) return true
        val movedM = distanceMeters(prev.lat, prev.lon, next.lat, next.lon)
        val thresholdM = maxOf(MIN_JITTER_THRESHOLD_M, next.accuracyMeters.coerceAtLeast(0.0))
        return movedM >= thresholdM
    }

    /** #2 Determines whether the person is approaching home, leaving home, or stationary. */
    fun travelDirection(
        prevDistanceM: Double?,
        curDistanceM: Double,
        minDeltaM: Double = 50.0,
    ): TravelDirection {
        if (prevDistanceM == null) return TravelDirection.STATIONARY
        val delta = curDistanceM - prevDistanceM
        return when {
            delta <= -minDeltaM -> TravelDirection.APPROACHING
            delta >= minDeltaM -> TravelDirection.LEAVING
            else -> TravelDirection.STATIONARY
        }
    }

    fun formatDistance(meters: Double): String =
        if (meters < 1_000.0) {
            "${meters.toInt()} m"
        } else {
            String.format(Locale.US, "%.1f km", meters / 1_000.0)
        }

    /** #1 Produces a concise, human-readable label for a family member's presence card. */
    fun formatPlaceLabel(
        fix: PlaceFix,
        distanceFromHomeM: Double? = null,
        direction: TravelDirection = TravelDirection.STATIONARY,
    ): String {
        val base = when {
            fix.zoneName.isNotBlank() && !fix.zoneName.equals("not_home", true) -> fix.zoneName.trim()
            fix.placeName.isNotBlank() -> fix.placeName.trim()
            fix.city.isNotBlank() -> fix.city.trim()
            fix.isDriving -> "Driving"
            else -> "Away"
        }
        val parts = mutableListOf<String>()
        parts += if (fix.isDriving && base != "Driving") "Driving near $base" else base
        if (distanceFromHomeM != null && !base.equals("Home", ignoreCase = true) && distanceFromHomeM >= 150.0) {
            parts += formatDistance(distanceFromHomeM)
        }
        if (direction != TravelDirection.STATIONARY) {
            parts += direction.label
        }
        return parts.joinToString(" · ")
    }

    /** #4 Generates a 1-tap map URL for Google Maps, Apple Maps, or OpenStreetMap. */
    fun mapLink(lat: Double, lon: Double, config: PlacesConfig = PlacesConfig()): String {
        val zoom = config.mapZoom.coerceIn(1, 20)
        val latS = String.format(Locale.US, "%.6f", lat)
        val lonS = String.format(Locale.US, "%.6f", lon)
        return when (config.mapProvider.lowercase()) {
            PlacesConfig.PROVIDER_APPLE -> "https://maps.apple.com/?ll=$latS,$lonS&z=$zoom"
            PlacesConfig.PROVIDER_OSM -> "https://www.openstreetmap.org/?mlat=$latS&mlon=$lonS#map=$zoom/$latS/$lonS"
            else -> "https://www.google.com/maps/search/?api=1&query=$latS,$lonS"
        }
    }
}

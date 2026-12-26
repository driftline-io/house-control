package com.houseconsole.app

import com.houseconsole.app.core.PlaceFix
import com.houseconsole.app.core.PlacesConfig
import com.houseconsole.app.core.PlacesPolicy
import com.houseconsole.app.core.TravelDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacesAndLocationTest {

    @Test
    fun placesPolicy_filtersJitterComputesDistanceDirectionLabelsAndLinks() {
        val cfg = PlacesConfig(useGpsAccuracyFilter = true, mapProvider = PlacesConfig.PROVIDER_OSM, mapZoom = 16)
        val home = PlaceFix(-33.8688, 151.2093, accuracyMeters = 15.0, zoneName = "Home")
        val jitter = PlaceFix(-33.86881, 151.20931, accuracyMeters = 20.0)
        assertFalse(PlacesPolicy.shouldAcceptMove(home, jitter, cfg))

        val away = PlaceFix(-33.8500, 151.2093, accuracyMeters = 15.0, placeName = "Circular Quay", isDriving = true)
        assertTrue(PlacesPolicy.shouldAcceptMove(home, away, cfg))

        val dist = PlacesPolicy.distanceMeters(home.lat, home.lon, away.lat, away.lon)
        assertTrue(dist in 1900.0..2300.0)

        val dir = PlacesPolicy.travelDirection(prevDistanceM = 3_000.0, curDistanceM = dist)
        assertEquals(TravelDirection.APPROACHING, dir)

        val label = PlacesPolicy.formatPlaceLabel(away, distanceFromHomeM = dist, direction = dir)
        assertTrue(label.contains("Circular Quay"))
        assertTrue(label.contains("heading home"))
        assertTrue(label.contains("km"))

        val osm = PlacesPolicy.mapLink(away.lat, away.lon, cfg)
        assertTrue(osm.startsWith("https://www.openstreetmap.org/"))
        val google = PlacesPolicy.mapLink(away.lat, away.lon, PlacesConfig(mapProvider = PlacesConfig.PROVIDER_GOOGLE))
        assertTrue(google.startsWith("https://www.google.com/maps/"))
        val apple = PlacesPolicy.mapLink(away.lat, away.lon, PlacesConfig(mapProvider = PlacesConfig.PROVIDER_APPLE))
        assertTrue(apple.startsWith("https://maps.apple.com/"))
    }
}

package com.houseconsole.app.positioning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RoomClassifierTest {

    private fun ap(bssid: String, rssi: Int, freq: Int = 5180, ssid: String = "HomeWifi") =
        ApReading(bssid = bssid.lowercase(), ssid = ssid, rssi = rssi, frequencyMhz = freq)

    private fun room(name: String, vararg aps: Pair<String, ApStats>, samples: List<Map<String, Int>> = emptyList()) =
        RoomProfile(roomName = name, areaId = name.lowercase().replace(' ', '_'), aps = aps.toMap(), samples = samples)

    @Test
    fun `weighted euclidean and kNN classifies matching room with high confidence`() {
        val kitchen = room(
            "Kitchen",
            "aa:bb:cc:00:00:01" to ApStats(-48.0, 1.5, 5180, "HomeWifi", 5),
            "aa:bb:cc:00:00:02" to ApStats(-72.0, 2.0, 5240, "HomeWifi", 5),
            samples = listOf(
                mapOf("aa:bb:cc:00:00:01" to -47, "aa:bb:cc:00:00:02" to -71),
                mapOf("aa:bb:cc:00:00:01" to -49, "aa:bb:cc:00:00:02" to -73),
                mapOf("aa:bb:cc:00:00:01" to -48, "aa:bb:cc:00:00:02" to -72),
            ),
        )
        val office = room(
            "Office",
            "aa:bb:cc:00:00:01" to ApStats(-74.0, 2.0, 5180, "HomeWifi", 5),
            "aa:bb:cc:00:00:02" to ApStats(-46.0, 1.5, 5240, "HomeWifi", 5),
            samples = listOf(
                mapOf("aa:bb:cc:00:00:01" to -73, "aa:bb:cc:00:00:02" to -45),
                mapOf("aa:bb:cc:00:00:01" to -75, "aa:bb:cc:00:00:02" to -47),
            ),
        )

        val clf = RoomClassifier()
        clf.setProfile(CalibrationProfile(rooms = listOf(kitchen, office)), persist = false)

        val detected = clf.classify(
            mapOf(
                "aa:bb:cc:00:00:01" to ap("aa:bb:cc:00:00:01", -49, 5180),
                "aa:bb:cc:00:00:02" to ap("aa:bb:cc:00:00:02", -71, 5240),
            ),
        )
        assertNotNull(detected)
        assertEquals("Kitchen", detected!!.roomName)
        assertTrue("Expected high confidence, got ${detected.confidence}", detected.confidence > 0.7f)
    }

    @Test
    fun `5GHz radios outweigh 2_4GHz radios when breaking close ties`() {
        // BSSID 1 is 5 GHz (weight 1.5x); BSSID 2 is 2.4 GHz (weight 0.7x).
        // Live scan matches Living Room on 5 GHz (exact) and is 10 dB off on 2.4 GHz,
        // while matching Bedroom on 2.4 GHz (exact) and 10 dB off on 5 GHz.
        val living = room(
            "Living Room",
            "11:11:11:11:11:01" to ApStats(-50.0, 0.0, 5220),
            "11:11:11:11:11:02" to ApStats(-60.0, 0.0, 2437),
        )
        val bedroom = room(
            "Bedroom",
            "11:11:11:11:11:01" to ApStats(-60.0, 0.0, 5220),
            "11:11:11:11:11:02" to ApStats(-50.0, 0.0, 2437),
        )

        val clf = RoomClassifier()
        clf.setProfile(CalibrationProfile(rooms = listOf(living, bedroom)), persist = false)

        val detected = clf.classify(
            mapOf(
                "11:11:11:11:11:01" to ap("11:11:11:11:11:01", -50, 5220),
                "11:11:11:11:11:02" to ap("11:11:11:11:11:02", -50, 2437),
            ),
        )
        assertNotNull(detected)
        assertEquals("5 GHz match should outweigh 2.4 GHz match", "Living Room", detected!!.roomName)
    }

    @Test
    fun `missing calibrated BSSID applies -95 dBm floor penalty`() {
        val kitchen = room(
            "Kitchen",
            "aa:00:00:00:00:01" to ApStats(-52.0, 0.0, 5180),
            "aa:00:00:00:00:02" to ApStats(-55.0, 0.0, 5240),
        )
        val garage = room(
            "Garage",
            "aa:00:00:00:00:01" to ApStats(-52.0, 0.0, 5180),
        )

        val clf = RoomClassifier()
        clf.setProfile(CalibrationProfile(rooms = listOf(kitchen, garage)), persist = false)

        // Only AP 1 is visible; AP 2 (which is strong in Kitchen) is completely out of range -> penalized at -95 dBm
        val detected = clf.classify(
            mapOf("aa:00:00:00:00:01" to ap("aa:00:00:00:00:01", -52, 5180)),
        )
        assertNotNull(detected)
        assertEquals("Garage", detected!!.roomName)
    }

    @Test
    fun `hysteresis prevents single-scan boundary flicker and switches after consecutive matches`() {
        val kitchen = room(
            "Kitchen",
            "bb:00:00:00:00:01" to ApStats(-55.0, 0.0, 5180),
            "bb:00:00:00:00:02" to ApStats(-65.0, 0.0, 5240),
        )
        val dining = room(
            "Dining",
            "bb:00:00:00:00:01" to ApStats(-62.0, 0.0, 5180),
            "bb:00:00:00:00:02" to ApStats(-58.0, 0.0, 5240),
        )

        val clf = RoomClassifier(consecutiveRequired = 2, strongMarginDb = 15.0)
        clf.setProfile(CalibrationProfile(rooms = listOf(kitchen, dining)), persist = false)

        // Lock onto Kitchen first
        val first = clf.classify(
            mapOf(
                "bb:00:00:00:00:01" to ap("bb:00:00:00:00:01", -55, 5180),
                "bb:00:00:00:00:02" to ap("bb:00:00:00:00:02", -65, 5240),
            ),
        )
        assertEquals("Kitchen", first?.roomName)

        // Single noisy boundary scan slightly favouring Dining -> should HOLD Kitchen
        val boundaryScan = mapOf(
            "bb:00:00:00:00:01" to ap("bb:00:00:00:00:01", -61, 5180),
            "bb:00:00:00:00:02" to ap("bb:00:00:00:00:02", -59, 5240),
        )
        val afterOne = clf.classify(boundaryScan)
        assertEquals("Should hold Kitchen on 1st boundary scan", "Kitchen", afterOne?.roomName)

        // Second consecutive scan favouring Dining -> should now SWITCH to Dining
        val afterTwo = clf.classify(boundaryScan)
        assertEquals("Should switch to Dining on 2nd consecutive scan", "Dining", afterTwo?.roomName)
    }

    @Test
    fun `json persistence round-trips rooms_fingerprint_json cleanly`() {
        val tmp = File.createTempFile("rooms_fingerprint_test", ".json").apply { deleteOnExit() }
        val clf1 = RoomClassifier(storageFile = tmp)
        val profile = RoomClassifier.buildRoomProfile(
            roomName = "Office",
            areaId = "office",
            captures = listOf(
                mapOf("cc:00:00:00:00:01" to ap("cc:00:00:00:00:01", -50, 5180)),
                mapOf("cc:00:00:00:00:01" to ap("cc:00:00:00:00:01", -54, 5180)),
            ),
        )
        clf1.upsertRoom(profile)
        clf1.updateFilters(listOf("HomeWifi"), listOf("74:83:c2"))

        val clf2 = RoomClassifier(storageFile = tmp)
        assertEquals(1, clf2.profile.value.rooms.size)
        assertEquals("Office", clf2.profile.value.rooms[0].roomName)
        assertEquals(-52.0, clf2.profile.value.rooms[0].aps["cc:00:00:00:00:01"]!!.meanRssi, 0.01)
        assertEquals(2.0, clf2.profile.value.rooms[0].aps["cc:00:00:00:00:01"]!!.stdDev, 0.01)
        assertEquals(listOf("HomeWifi"), clf2.profile.value.ssidFilter)
        assertEquals(listOf("74:83:c2"), clf2.profile.value.bssidPrefixes)
    }
}

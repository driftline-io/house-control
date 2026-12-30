package com.houseconsole.tv

import com.houseconsole.tv.core.TvArea
import com.houseconsole.tv.core.TvCompanionResolvers
import com.houseconsole.tv.core.TvDomainResolver
import com.houseconsole.tv.core.TvEntity
import com.houseconsole.tv.core.TvEntityConfig
import com.houseconsole.tv.core.TvEvConfig
import com.houseconsole.tv.core.TvForecastDay
import com.houseconsole.tv.core.TvHaUser
import com.houseconsole.tv.core.TvLiveState
import com.houseconsole.core.ha.NightSkyEngine
import com.houseconsole.tv.core.TvPairingServer
import com.houseconsole.tv.core.TvPairingSession
import com.houseconsole.tv.core.TvPersonRole
import com.houseconsole.tv.core.TvSharedHomeConfig
import com.houseconsole.tv.core.TvTariffConfig
import com.houseconsole.tv.core.TvUrlPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.Socket
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime

class TvDomainAndPairingTest {

    @Test
    fun urlPolicyCoversEdgeSchemesLocalRangesAndHaManifest() {
        assertEquals("", TvUrlPolicy.normalizeUrl("   ", defaultHttps = true))
        assertEquals("", TvUrlPolicy.normalizeUrl("ftp://example.com", defaultHttps = true))
        assertEquals("https://mybox:8123", TvUrlPolicy.normalizeUrl("mybox:8123", defaultHttps = true))
        assertEquals("http://172.16.0.10:8123", TvUrlPolicy.normalizeUrl("172.16.0.10:8123", defaultHttps = true))
        assertEquals("https://169.254.1.2:8123", TvUrlPolicy.normalizeUrl("169.254.1.2:8123", defaultHttps = true))
        assertEquals("https://100.64.10.20:8123", TvUrlPolicy.normalizeUrl("100.64.10.20:8123", defaultHttps = true))
        assertEquals("http://ha.internal:8123", TvUrlPolicy.normalizeUrl("ha.internal:8123", defaultHttps = true))
        assertFalse(TvUrlPolicy.isLocalAddress(""))
        assertFalse(TvUrlPolicy.isLocalHost("999.1.1.1"))
        assertFalse(TvUrlPolicy.isLocalHost("172.32.0.1"))
        assertFalse(TvUrlPolicy.sameOrigin("ftp://ha.example.com", "ftp://ha.example.com"))
        assertEquals("ws://192.168.1.5:8123/api/websocket", TvUrlPolicy.toWebSocketUrl("http://192.168.1.5:8123/"))
        assertEquals("wss://ha.example.com/api/websocket", TvUrlPolicy.toWebSocketUrl("ha.example.com"))

        val validManifest = """{"name":"Home Assistant","start_url":"/"}"""
        assertTrue(TvUrlPolicy.isValidHaManifest("application/manifest+json", validManifest))
        assertTrue(TvUrlPolicy.isValidHaManifest("application/json", validManifest))
        assertFalse(TvUrlPolicy.isValidHaManifest("text/html", validManifest))
        assertFalse(TvUrlPolicy.isValidHaManifest("application/json", """{"name":"Other"}"""))
        assertFalse(TvUrlPolicy.isValidHaManifest("application/json", ""))
        assertFalse(TvUrlPolicy.isValidHaManifest("application/json", "x".repeat(65_000)))
    }

    @Test
    fun tariffWindowsHandleFlatTouOvernightWrapAndCurrencyFallback() {
        val disabled = TvTariffConfig(enabled = false)
        assertNull(disabled.currentWindow(12))
        assertEquals("$", disabled.resolvedCurrency())

        val flat = TvTariffConfig(enabled = true, currency = "AUD", useTou = false, flatRate = 0.29)
        assertEquals("AUD", flat.resolvedCurrency())
        assertEquals("Flat", flat.currentWindow(3)?.label)
        assertEquals(0.29, flat.currentWindow(18)!!.ratePerKwh, 0.001)

        val tou = TvTariffConfig(
            enabled = true,
            useTou = true,
            peakRate = 0.52,
            shoulderRate = 0.30,
            offPeakRate = 0.18,
            peakStartHour = 16,
            peakEndHour = 21,
            offPeakStartHour = 22,
            offPeakEndHour = 7,
        )
        assertEquals("Peak", tou.currentWindow(17)?.label)
        assertEquals("Off-Peak", tou.currentWindow(23)?.label)
        assertEquals("Off-Peak", tou.currentWindow(4)?.label)
        assertEquals("Shoulder", tou.currentWindow(10)?.label)
    }

    @Test
    fun energyFlowDecompositionHandlesBatteryDischargeAndGridImport() {
        val flows = TvDomainResolver.computeEnergyFlows(
            solarKw = 1.0,
            loadKw = 5.0,
            batteryKw = -2.5,
            importKw = 1.5,
            exportKw = 0.0,
            carKw = 0.0,
        )
        assertEquals(1.0, flows.solarToHome, 0.01)
        assertEquals(2.5, flows.batteryToHome, 0.01)
        assertEquals(1.5, flows.gridToHome, 0.01)
        assertEquals(0.0, flows.solarToGrid, 0.01)

        val entities = mapOf(
            "sensor.solar_power" to TvEntity("sensor.solar_power", "200", buildJsonObject { put("unit_of_measurement", "W") }),
            "sensor.battery_power" to TvEntity("sensor.battery_power", "-2.1", buildJsonObject { put("unit_of_measurement", "kW") }),
            "sensor.battery_soc" to TvEntity("sensor.battery_soc", "64"),
            "sensor.bat_cap" to TvEntity("sensor.bat_cap", "20"),
            "sensor.grid_import_power" to TvEntity("sensor.grid_import_power", "0.0"),
            "sensor.grid_export_power" to TvEntity("sensor.grid_export_power", "0.0"),
            "sensor.d_pv" to TvEntity("sensor.d_pv", "18.0"),
            "sensor.d_imp" to TvEntity("sensor.d_imp", "2.0"),
            "sensor.d_exp" to TvEntity("sensor.d_exp", "4.0"),
        )
        val batCfg = TvEntityConfig(
            batteryCapacity = "sensor.bat_cap",
            dailyPv = "sensor.d_pv",
            dailyGridImport = "sensor.d_imp",
            dailyGridExport = "sensor.d_exp",
        )
        val batSummary = TvDomainResolver.resolveEnergy(entities, batCfg, emptyList(), nowHour = 20)
        assertEquals("The battery is powering the house", batSummary.headline)
        assertEquals(12.8, batSummary.storedKwh!!, 0.05)
        assertEquals(16.0, batSummary.dailyHomeKwh!!, 0.05)
        assertEquals(88, batSummary.selfPoweredPct)

        val gridEntities = mapOf(
            "sensor.solar_power" to TvEntity("sensor.solar_power", "0.0"),
            "sensor.grid_import_power" to TvEntity("sensor.grid_import_power", "3.4"),
            "sensor.grid_export_power" to TvEntity("sensor.grid_export_power", "0.0"),
        )
        assertEquals("Drawing power from the grid", TvDomainResolver.resolveEnergy(gridEntities, TvEntityConfig(), emptyList(), 22).headline)
    }

    @Test
    fun resolveRoomsCamerasDoorbellEvAutoDiscoveryMediaWeatherFamilyAndSecurity() {
        val nowMs = 1_765_000_000_000L
        val areas = listOf(TvArea("kitchen", "Kitchen"), TvArea("empty_room", "Storage"))
        val areaOf = mapOf(
            "light.island" to "kitchen",
            "climate.kitchen" to "kitchen",
            "cover.blind" to "kitchen",
            "switch.coffee" to "kitchen",
            "switch.ev_charging" to "kitchen", // excluded from room switches
            "fan.range" to "kitchen",
            "media_player.hub" to "kitchen",
            "camera.front_doorbell" to "kitchen",
        )
        val entities = mapOf(
            "light.island" to TvEntity("light.island", "on", buildJsonObject { put("brightness", 128) }),
            "climate.kitchen" to TvEntity("climate.kitchen", "cool", buildJsonObject { put("current_temperature", 23.5) }),
            "cover.blind" to TvEntity("cover.blind", "open"),
            "switch.coffee" to TvEntity("switch.coffee", "off"),
            "switch.ev_charging" to TvEntity("switch.ev_charging", "on"),
            "fan.range" to TvEntity("fan.range", "off"),
            "media_player.hub" to TvEntity(
                "media_player.hub",
                "playing",
                buildJsonObject {
                    put("media_title", "Midnight City")
                    put("media_artist", "M83")
                    put("media_album_name", "Hurry Up")
                    put("volume_level", 0.42)
                    put("entity_picture", "/api/media_proxy/1")
                },
                lastChangedSec = 50.0,
            ),
            "camera.front_doorbell" to TvEntity("camera.front_doorbell", "idle", buildJsonObject { put("friendly_name", "Front Doorbell") }),
            "binary_sensor.front_doorbell_person" to TvEntity(
                "binary_sensor.front_doorbell_person",
                "on",
                buildJsonObject { put("device_class", "motion"); put("friendly_name", "Doorbell Person") },
                lastChangedSec = (nowMs - 4_000L) / 1000.0,
            ),
            "sensor.tesla_battery" to TvEntity("sensor.tesla_battery", "71", buildJsonObject { put("device_class", "battery"); put("friendly_name", "Model 3 Battery") }),
            "sensor.ev_charger_power" to TvEntity("sensor.ev_charger_power", "7.4", buildJsonObject { put("unit_of_measurement", "kW") }),
            "weather.home" to TvEntity("weather.home", "partlycloudy", buildJsonObject { put("temperature", 22.0); put("humidity", 55); put("wind_speed", 18.0); put("uv_index", 6.0) }),
            "sun.sun" to TvEntity("sun.sun", "above_horizon", buildJsonObject { put("elevation", 42.0) }),
            "person.jordan" to TvEntity("person.jordan", "home", buildJsonObject { put("source", "device_tracker.jordan_phone") }),
            "device_tracker.jordan_phone" to TvEntity("device_tracker.jordan_phone", "home", buildJsonObject { put("battery_level", 88) }),
            "person.sam" to TvEntity("person.sam", "not_home"),
            "lock.front" to TvEntity("lock.front", "locked"),
            "lock.back" to TvEntity("lock.back", "unlocked"),
            "alarm_control_panel.home" to TvEntity("alarm_control_panel.home", "armed_away"),
            "cover.garage_door" to TvEntity("cover.garage_door", "closed", buildJsonObject { put("device_class", "garage") }),
            "scene.relax" to TvEntity("scene.relax", "scening"),
            "timer.kitchen_ac_auto_off" to TvEntity(
                "timer.kitchen_ac_auto_off",
                "active",
                buildJsonObject { put("finishes_at", Instant.ofEpochMilli(nowMs + 75 * 60_000L).toString()) },
            ),
        )

        val rooms = TvDomainResolver.resolveRooms(entities, areas, areaOf)
        assertEquals(1, rooms.size)
        assertEquals(1, rooms[0].lightsOn)
        assertEquals(50, rooms[0].lights[0].brightnessPct)
        assertEquals(1, rooms[0].activeClimates)
        assertEquals(1, rooms[0].openCovers)
        assertEquals(1, rooms[0].switches.size)
        assertEquals(23.5, rooms[0].tempC!!, 0.01)

        val live = TvLiveState(
            entities = entities,
            visibleEntities = entities,
            areas = areas,
            visibleAreas = areas,
            areaOf = areaOf,
            sharedConfig = TvSharedHomeConfig(entities = TvEntityConfig(primaryLock = "lock.front")),
        )
        val pip = TvDomainResolver.resolveDoorbellPipTrigger(live, nowMs = nowMs)
        assertNotNull(pip)
        assertEquals("camera.front_doorbell", pip!!.camera.entity.id)
        assertEquals("lock.front", pip.primaryLock?.id)
        assertNull(TvDomainResolver.resolveDoorbellPipTrigger(live, nowMs = nowMs + 60_000L))

        val autoEvs = TvDomainResolver.resolveEvs(entities, TvEntityConfig())
        assertEquals(1, autoEvs.size)
        assertTrue(autoEvs[0].isCharging)
        assertEquals("Model 3", autoEvs[0].name)

        val legacyEvs = TvDomainResolver.resolveEvs(
            mapOf("sensor.leaf_soc" to TvEntity("sensor.leaf_soc", "55")),
            TvEntityConfig(evName = "Leaf", evBatteryLevel = "sensor.leaf_soc"),
        )
        assertEquals(1, legacyEvs.size)
        assertEquals("Leaf", legacyEvs[0].name)

        val weather = TvDomainResolver.resolveWeather(entities, TvEntityConfig(), listOf(TvForecastDay("2026-12-24", "sunny", 26.0, 14.0, 10)))
        assertEquals("Partly cloudy", weather?.conditionLabel)
        assertEquals(42.0, weather!!.sunElevation, 0.01)
        assertEquals("Clear night", TvDomainResolver.weatherLabel("clear-night"))
        assertEquals("Heavy rain", TvDomainResolver.weatherLabel("pouring"))
        assertEquals("Weather", TvDomainResolver.weatherLabel(null))

        val media = TvDomainResolver.resolveNowPlaying(entities)
        assertEquals("Midnight City", media?.title)
        assertEquals(42, media?.volumePct)

        val family = TvDomainResolver.resolveFamily(entities)
        assertEquals(2, family.size)
        assertEquals(88, family.first { it.entityId == "person.jordan" }.batteryPct)
        assertEquals("Away", family.first { it.entityId == "person.sam" }.state)

        val sec = TvDomainResolver.resolveSecurity(entities, TvEntityConfig(primaryLock = "lock.front"))
        assertEquals("lock.front", sec.locks[0].id)
        assertFalse(sec.allLocked)
        assertTrue(sec.alarmArmed)
        assertEquals(1, sec.entryCovers.size)

        assertEquals(1, TvDomainResolver.resolveScenes(entities).size)
        assertEquals("Off in 1h 15m", TvDomainResolver.resolveClimateAutoOffText("climate.kitchen", entities, nowMs))
        assertNull(TvDomainResolver.resolveClimateAutoOffText("climate.missing", entities, nowMs))
    }

    @Test
    fun tvLiveStateHomeNameFallbackAndMoonPhasesWork() {
        val def = TvLiveState()
        assertEquals("House Control", def.homeName)
        assertTrue(def.isRestricted)
        val zoneState = TvLiveState(entities = mapOf("zone.home" to TvEntity("zone.home", "zoning", buildJsonObject { put("friendly_name", "Cedar Villa") })))
        assertEquals("Cedar Villa", zoneState.homeName)
        val cfgState = zoneState.copy(configuredHomeName = "Oakridge", currentUser = TvHaUser("1", "Admin", isAdmin = true, isOwner = true))
        assertEquals("Oakridge", cfgState.homeName)
        assertFalse(cfgState.isRestricted)
        assertFalse(cfgState.forcedKidMode)

        val childState = TvLiveState(personRole = TvPersonRole.CHILD, policyReady = true)
        assertTrue(childState.forcedKidMode)

        val phases = (0..29).map { d -> NightSkyEngine.moonPhaseName(ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, ZoneOffset.UTC).plusDays(d.toLong())) }.toSet()
        assertTrue("Expected at least 6 distinct moon phases across 30 days, got $phases", phases.size >= 6)

        val ent = TvEntity("sensor.list", "ok", JsonObject(mapOf("items" to JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("b"))))))
        assertEquals(listOf("a", "b"), ent.strings("items"))
        assertEquals(null, ent.intVal("items"))
    }

    @Test
    fun pairingServerHandlesGetInvalidPostLockoutOriginAndSuccessEndToEnd() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var savedName: String? = null
        val server = TvPairingServer(scope, allowBrowserCleartextFallback = true) { sub ->
            savedName = sub.homeName
            Result.success(sub.homeName.ifBlank { "Oakridge House" })
        }
        try {
            server.start()
            val sess = waitForSession(server)
            assertTrue(sess.running)
            assertTrue(sess.pairUrl.startsWith("http://${sess.lanIp}:${sess.port}/#pair="))
            assertEquals("http://${sess.lanIp}:${sess.port}", sess.shortUrl)

            // 1. GET / returns pairing form HTML
            val getOk = sendHttp(sess.lanIp, sess.port, "GET", "/?pair=${sess.nonce}", hostHeader = "${sess.lanIp}:${sess.port}")
            assertTrue(getOk.startsWith("HTTP/1.1 200 OK"))
            assertTrue(getOk.contains("House Control TV"))

            // 2. Wrong Origin returns 403 Forbidden
            val badOrigin = sendHttp(sess.lanIp, sess.port, "GET", "/", hostHeader = "${sess.lanIp}:${sess.port}", originHeader = "http://evil.example.com")
            assertTrue(badOrigin.startsWith("HTTP/1.1 403 Forbidden"))

            // 3. Unknown path returns 404 Not Found
            val notFound = sendHttp(sess.lanIp, sess.port, "GET", "/unknown", hostHeader = "${sess.lanIp}:${sess.port}")
            assertTrue(notFound.startsWith("HTTP/1.1 404 Not Found"))

            // 4. GET with invalid nonce shows warning
            val badNonce = sendHttp(sess.lanIp, sess.port, "GET", "/pair?pair=deadbeef", hostHeader = "${sess.lanIp}:${sess.port}")
            assertTrue(badNonce.contains("Invalid or expired QR link"))

            // 5. Verify direct credential check helper
            assertTrue(server.verifyCredentials(sess.pin, sess.nonce))
            assertFalse(server.verifyCredentials("000000", "bad"))
            assertFalse(server.verifyCredentials(sess.pin, sess.nonce, nowMs = System.currentTimeMillis() + 600_000L))

            // 6. Valid POST pairs and shuts server down cleanly
            val body = listOf(
                "pin" to sess.pin,
                "nonce" to sess.nonce,
                "home_name" to "Oakridge",
                "local_url" to "http://192.168.1.50:8123",
                "token" to "sample-token",
            ).joinToString("&") { (k, v) -> "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}" }
            val postOk = sendHttp(sess.lanIp, sess.port, "POST", "/pair", hostHeader = "${sess.lanIp}:${sess.port}", body = body)
            assertTrue("Expected 200 OK, got: ${postOk.lineSequence().firstOrNull()}", postOk.startsWith("HTTP/1.1 200 OK"))
            assertTrue(postOk.contains("Connected to Oakridge"))
            assertEquals("Oakridge", savedName)

            // Wait for stop() cleanup
            delay(150)
            assertFalse(server.session.value.running)
        } finally {
            server.stop()
            scope.cancel()
        }
    }

    @Test
    fun pairingServerRotatesPinAndLocksAfterFiveFailedAttempts() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = TvPairingServer(scope, allowBrowserCleartextFallback = true) { Result.success("Home") }
        try {
            server.start()
            val initial = waitForSession(server)
            val wrongPin = if (initial.pin == "000000") "111111" else "000000"
            val body = "pin=$wrongPin&nonce=${initial.nonce}&local_url=http%3A%2F%2F192.168.1.1%3A8123&token=x"
            repeat(5) {
                val resp = sendHttp(initial.lanIp, initial.port, "POST", "/pair", hostHeader = "${initial.lanIp}:${initial.port}", body = body)
                assertTrue(resp.startsWith("HTTP/1.1 403 Forbidden"))
            }
            val rotated = server.session.value
            assertNotEquals(initial.nonce, rotated.nonce)
            assertNotNull(rotated.statusMessage)
            val lockedResp = sendHttp(rotated.lanIp, rotated.port, "POST", "/pair", hostHeader = "${rotated.lanIp}:${rotated.port}", body = body)
            assertTrue(lockedResp.startsWith("HTTP/1.1 429 Too Many Requests"))

            assertTrue(TvPairingServer.isAllowedPeer(InetAddress.getByName("127.0.0.1")))
            assertTrue(TvPairingServer.isAllowedPeer(InetAddress.getByName("fd12:3456::1")))
            assertFalse(TvPairingServer.isAllowedPeer(null))

            val expiredPass = com.houseconsole.tv.core.TvAccessControl.resolveActivePolicy(
                userId = "u_guest",
                userName = "Guest",
                isAdmin = false,
                policies = listOf(com.houseconsole.tv.core.TvUserAccessPolicy(userId = "u_guest", displayName = "Guest", expiresAtMs = 1_000L)),
                nowMs = 5_000L,
            )
            assertTrue(com.houseconsole.tv.core.TvAccessControl.isExpiredPolicy(expiredPass, nowMs = 5_000L))
            assertTrue(com.houseconsole.tv.core.TvAccessControl.allowedTabKeys(expiredPass, isAdmin = false).isEmpty())
            assertTrue(com.houseconsole.tv.core.TvAccessControl.allowedTabKeys(policy = null, isAdmin = false, policyReady = false).isEmpty())
            val weatherOnly = com.houseconsole.tv.core.TvUserAccessPolicy(
                userId = "u_weather",
                displayName = "Weather",
                allowedSubViews = listOf(com.houseconsole.core.ha.SpaceMigration.SUBVIEW_WEATHER),
            )
            assertTrue("Climate" in com.houseconsole.tv.core.TvAccessControl.allowedTabKeys(weatherOnly, isAdmin = false, policyReady = true))
            assertFalse(TvUrlPolicy.isLocalAddress("http://100.64.10.20:8123"))

            // Security & Lighting parity checks
            assertEquals(3, com.houseconsole.core.ha.CoreWledAndAudioDsp.computeNightMinStep(10, -10, minFloorPct = 3))
            listOf(
                "/etc/passwd",
                "/api/camera_proxy/camera.front/../../local/a.png",
                "/api/camera_proxy/camera.front/%2e%2e/a.png",
                "/api/local\\secret.png",
                "/api/config",
                "/api/auth/providers",
                "/api/services",
                "/api/states",
                "/api/lovelace/config",
                "/api/websocket",
                "/api/hassio/info",
                "/local/ok\u0000.png",
            ).forEach { badPath ->
                assertNull(
                    "Expected blocked path: $badPath",
                    com.houseconsole.tv.core.TvHaDataFetchers.proxyImage(
                        baseUrl = "http://192.168.1.20:8123",
                        token = "tok",
                        path = badPath,
                        isCameraAllowed = { true },
                        noRedirectHttp = okhttp3.OkHttpClient(),
                    ),
                )
            }
            assertNull(
                com.houseconsole.tv.core.TvHaDataFetchers.selectReachableBaseUrl(
                    com.houseconsole.tv.core.TvConnectionConfig(haLocalUrl = "http://127.0.0.1:9"),
                    token = "tok",
                    noRedirectHttp = okhttp3.OkHttpClient(),
                ),
            )
            assertFalse(TvPairingServer.isAllowedRequestOrigin(emptyMap(), rotated))
        } finally {
            server.stop()
            scope.cancel()
        }
    }

    @Test
    fun pairingServerEnforcesEncryptedPairV2OverLan() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val saved = mutableListOf<com.houseconsole.tv.core.TvPairingSubmission>()
        val server = TvPairingServer(scope) { sub ->
            saved += sub
            Result.success(sub.homeName.ifBlank { "Home" })
        }
        try {
            server.start()
            val s = waitForSession(server)
            val cleartext = sendHttp(
                s.lanIp, s.port, "POST", "/pair",
                hostHeader = "${s.lanIp}:${s.port}",
                body = "pin=${s.pin}&nonce=${s.nonce}&local_url=http%3A%2F%2F192.168.1.2%3A8123&token=t",
            )
            assertTrue("Expected 426 Upgrade Required, got: ${cleartext.lineSequence().firstOrNull()}", cleartext.startsWith("HTTP/1.1 426"))

            val pubResp = sendHttp(s.lanIp, s.port, "GET", "/pair-pubkey", hostHeader = "${s.lanIp}:${s.port}")
            assertTrue(pubResp.startsWith("HTTP/1.1 200 OK"))
            val pubJson = pubResp.substringAfter("\r\n\r\n")
            val pubObj = kotlinx.serialization.json.Json.parseToJsonElement(pubJson) as JsonObject
            val serverPub = (pubObj["pubkey"] as JsonPrimitive).content
            val nonce = (pubObj["nonce"] as JsonPrimitive).content

            val clientKp = com.houseconsole.core.ha.TvPairingEnvelopeCrypto.generateKeyPair()
            val clientPub = com.houseconsole.core.ha.TvPairingEnvelopeCrypto.encodePublicKey(clientKp.public)
            val key = com.houseconsole.core.ha.TvPairingEnvelopeCrypto.deriveKey(clientKp.private, serverPub, s.pin, nonce, serverPub, clientPub)
            val env = com.houseconsole.core.ha.TvPairingEnvelopeCrypto.encrypt(
                buildJsonObject {
                    put("home_name", "Cedar")
                    put("local_url", "http://192.168.1.2:8123")
                    put("token", "tok-v2")
                }.toString(),
                key,
                "tv-pair-v2:$nonce",
            )
            val badBody = buildJsonObject {
                put("client_pub", clientPub)
                put("pin", if (s.pin == "000000") "111111" else "000000")
                put("nonce", nonce)
                put("envelope", env)
            }.toString()
            val badResp = sendHttp(s.lanIp, s.port, "POST", "/pair-v2", hostHeader = "${s.lanIp}:${s.port}", body = badBody)
            assertTrue(badResp.startsWith("HTTP/1.1 403 Forbidden"))

            val okBody = buildJsonObject {
                put("client_pub", clientPub)
                put("pin", s.pin)
                put("nonce", nonce)
                put("envelope", env)
            }.toString()
            val okResp = sendHttp(s.lanIp, s.port, "POST", "/pair-v2", hostHeader = "${s.lanIp}:${s.port}", body = okBody)
            assertTrue("Expected 200 OK, got: ${okResp.lineSequence().firstOrNull()}", okResp.startsWith("HTTP/1.1 200 OK"))
            assertEquals(1, saved.size)
            assertEquals("tok-v2", saved.single().token)
        } finally {
            server.stop()
            scope.cancel()
        }
    }

    private suspend fun waitForSession(server: TvPairingServer): TvPairingSession {
        repeat(40) {
            val s = server.session.value
            if (s.running && s.port > 0) return s
            delay(25)
        }
        error("Pairing server failed to start")
    }

    private fun sendHttp(
        host: String,
        port: Int,
        method: String,
        path: String,
        hostHeader: String,
        originHeader: String? = null,
        body: String = "",
    ): String {
        Socket(host, port).use { sock ->
            sock.soTimeout = 5_000
            val out = sock.getOutputStream()
            val bodyBytes = body.toByteArray(Charsets.UTF_8)
            val req = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: $hostHeader\r\n")
                if (originHeader != null) append("Origin: $originHeader\r\n")
                if (bodyBytes.isNotEmpty()) {
                    append("Content-Type: application/x-www-form-urlencoded\r\n")
                    append("Content-Length: ${bodyBytes.size}\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            out.write(req.toByteArray(Charsets.UTF_8))
            if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
            out.flush()
            return BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8)).readText()
        }
    }

    @Test
    fun companionResolversSurfaceAlertCallsGarageVehiclesAndGlanceStrip() {
        val alertCall = com.houseconsole.core.ha.CoreAlertCallsAndPairing.AlertCallSnapshot(
            callId = "ac1",
            preset = "doorbell",
            state = com.houseconsole.core.ha.CoreAlertCallsAndPairing.AlertCallState.RINGING,
            title = "Front Door",
            body = "Visitor waiting",
        )
        val brain = com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot(
            alertCalls = com.houseconsole.core.ha.CoreAlertCallsAndPairing.AlertCallsStateSnapshot(active = listOf(alertCall)),
        )
        val live = TvLiveState(
            currentUser = TvHaUser("u1", "Admin", isAdmin = true, isOwner = true),
            policyReady = true,
            haBrainState = brain,
            sharedConfig = TvSharedHomeConfig(
                entities = TvEntityConfig(evs = listOf(TvEvConfig(name = "Family SUV", prefix = "suv_"))),
            ),
            visibleEntities = mapOf(
                "sensor.suv_fuel_level" to TvEntity("sensor.suv_fuel_level", "68"),
                "lock.front_door" to TvEntity("lock.front_door", "locked"),
                "timer.pasta" to TvEntity("timer.pasta", "active"),
            ),
        )
        assertEquals("ac1", TvCompanionResolvers.resolveActiveAlertCall(live, emptySet())?.callId)
        assertNull(TvCompanionResolvers.resolveActiveAlertCall(live, setOf("ac1")))

        val garage = TvCompanionResolvers.resolveGarageVehicles(live)
        assertEquals(1, garage.size)
        assertEquals(68, garage.single().fuelPct)

        val strip = TvCompanionResolvers.buildLivingGlanceStrip(live)
        assertTrue(strip.any { it.label == "DOORS" && it.value == "All locked" })
        assertTrue(strip.any { it.label == "TIMERS" && it.value == "1 active" })
    }
}

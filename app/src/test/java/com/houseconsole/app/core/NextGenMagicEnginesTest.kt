package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class NextGenMagicEnginesTest {

    @Test
    fun attentionGravityPrioritizesDrivingThenFreshWakeThenConfidentRoomThenFallback() {
        val surfaces = listOf(
            AttentionGravityEngine.SurfaceCandidate("tab_k", AttentionGravityEngine.SurfaceKind.TABLET, "Kitchen Tablet", roomId = "kitchen", isScreenOn = false),
            AttentionGravityEngine.SurfaceCandidate("phone_l", AttentionGravityEngine.SurfaceKind.PHONE, "Phone", roomId = "living", isScreenOn = true),
            AttentionGravityEngine.SurfaceCandidate("car_1", AttentionGravityEngine.SurfaceKind.CAR, "Car", isDriving = true),
        )
        val driving = AttentionGravityEngine.route(
            AttentionGravityEngine.RouteInput(detectedRoomId = "kitchen", roomConfidence = 0.9f, surfaces = surfaces, hourOfDay = 8),
        )
        assertEquals(listOf("car_1"), driving.targetSurfaceIds)
        assertFalse(driving.isBroadcastFallback)
        assertEquals("morning_launch", driving.wakeContextMode)

        val noCar = surfaces.filterNot { it.kind == AttentionGravityEngine.SurfaceKind.CAR }
        val wake = AttentionGravityEngine.route(
            AttentionGravityEngine.RouteInput(
                detectedRoomId = "living",
                roomConfidence = 0.95f,
                lastWakeSurfaceId = "tab_k",
                lastWakeAtMs = 10_000L,
                nowMs = 40_000L,
                surfaces = noCar,
                hourOfDay = 20,
            ),
        )
        assertEquals(listOf("tab_k"), wake.targetSurfaceIds)
        assertEquals("evening_calm", wake.wakeContextMode)

        val roomMatch = AttentionGravityEngine.route(
            AttentionGravityEngine.RouteInput(detectedRoomId = "kitchen", roomConfidence = 0.80f, surfaces = noCar),
        )
        assertEquals(listOf("tab_k"), roomMatch.targetSurfaceIds)

        val ambiguous = AttentionGravityEngine.route(
            AttentionGravityEngine.RouteInput(detectedRoomId = "kitchen", roomConfidence = 0.30f, surfaces = noCar),
        )
        assertTrue(ambiguous.isBroadcastFallback)
        assertEquals(2, ambiguous.targetSurfaceIds.size)
    }

    @Test
    fun houseRunwayAddsWetWeatherBufferAndCalculatesEvShortfall() {
        val zone = ZoneId.of("Australia/Sydney")
        val now = ZonedDateTime.of(2026, 12, 23, 7, 15, 0, 0, zone).toInstant().toEpochMilli()
        val ev = EnergyNow.EvLive(
            name = "EV",
            charging = "not_charging",
            kw = 0.0,
            cable = "on",
            battery = 20.0,
            range = 40.0,
            rangeUnit = "km",
            where = "home",
            atHome = true,
        )
        val plan = HouseRunwayEngine.evaluate(
            HouseRunwayEngine.RunwayInput(
                eventTitle = "School Drop-Off",
                eventStartMs = now + 50L * 60_000L,
                baseTravelMinutes = 20,
                weatherCondition = "rainy",
                roundTripKm = 60.0,
                ev = ev,
                finishedApplianceNames = listOf("Washer"),
                nowMs = now,
                homeZone = zone,
            ),
        )
        assertNotNull(plan)
        assertEquals(8, plan!!.weatherBufferMinutes)
        assertEquals(28, plan.totalTravelMinutes)
        assertTrue(plan.recommendedChargeMinutes > 0)
        assertTrue(plan.dampApplianceWarning!!.contains("Washer"))
        assertEquals(HouseRunwayEngine.Urgency.SOON, plan.urgency)
    }

    @Test
    fun choreSlipstreamSuppressesEmptyShoppingAndRespectsMutedRooms() {
        val zone = ZoneId.of("Australia/Sydney")
        val eve = ZonedDateTime.of(2026, 12, 23, 20, 0, 0, 0, zone).toInstant().toEpochMilli()
        val cues = ChoreSlipstreamEngine.evaluate(
            ChoreSlipstreamEngine.SlipstreamInput(
                movieJustPaused = true,
                finishedLaundryName = "Dryer",
                laundryAreaId = "laundry",
                justArrivedHome = true,
                overdueEveningBatonLabel = "Bins out tonight",
                entryAreaId = "entry",
                nearShopName = "Corner Market",
                openShoppingCount = 0,
                mutedAreaIds = setOf("laundry"),
                nowMs = eve,
                homeZone = zone,
            ),
        )
        assertEquals(2, cues.size)
        assertTrue(cues.first { it.kind == ChoreSlipstreamEngine.CueKind.MOVIE_PAUSE_LAUNDRY }.whisperOnly)
        assertTrue(cues.none { it.kind == ChoreSlipstreamEngine.CueKind.PASSING_SHOP_GROCERIES })
    }

    @Test
    fun empathyPulseTriggersForLateToughCommute() {
        val zone = ZoneId.of("Australia/Sydney")
        val late = ZonedDateTime.of(2026, 12, 23, 22, 30, 0, 0, zone).toInstant().toEpochMilli()
        val plan = EmpathyPulseEngine.evaluate(
            EmpathyPulseEngine.EmpathyInput(
                justArrivedHome = true,
                typicalArrivalHour = 18,
                driveDurationMinutes = 52,
                harshDrivingEventCount = 3,
                isRaining = true,
                nowMs = late,
                homeZone = zone,
            ),
        )
        assertNotNull(plan)
        assertEquals(EmpathyPulseEngine.Kind.LATE_TOUGH_COMMUTE, plan!!.kind)
        assertEquals(10, plan.pathwayDimPct)
        assertEquals(2200, plan.pathwayKelvin)
        assertTrue(plan.muteBedrooms)
        assertTrue(plan.snoozeBatonsUntilMorning)
    }

    @Test
    fun wattageStethoscopeDetectsKettleAndShortCycling() {
        val base = 1_000_000L
        val samples = listOf(
            WattageStethoscopeEngine.Sample(base, 0.4, "kitchen", "Kitchen"),
            WattageStethoscopeEngine.Sample(base + 30_000L, 2.5, "kitchen", "Kitchen"),
            WattageStethoscopeEngine.Sample(base + 180_000L, 2.5, "kitchen", "Kitchen"),
            WattageStethoscopeEngine.Sample(base + 210_000L, 0.4, "kitchen", "Kitchen"),
        )
        val detected = WattageStethoscopeEngine.detectSignatures(samples)
        assertEquals(1, detected.size)
        assertEquals("Kettle?", detected[0].displayLabel)
        assertFalse(detected[0].userNamed)

        val custom = WattageStethoscopeEngine.detectSignatures(samples, mapOf(detected[0].id to "Blue Kettle"))
        assertEquals("Blue Kettle", custom[0].displayLabel)
        assertTrue(custom[0].userNamed)

        val shortCycleSamples = (0..12).map { i ->
            WattageStethoscopeEngine.Sample(
                epochMs = base + i * 120_000L,
                residualKw = if (i % 2 == 0) 0.2 else 0.45,
            )
        }
        assertNotNull(WattageStethoscopeEngine.detectShortCycling(shortCycleSamples, baselineCyclesPerHour = 3.0))
    }

    @Test
    fun helioTwinProjectsSunShaftsAndComputesCloudBoost() {
        val skyClear = HelioTwinEngine.skyTelemetry(
            solarKw = 5.0,
            pv1Kw = 2.0,
            pv2Kw = 3.0,
            calibratedPeakKw = 6.0,
            dayOfYear = 172,
            hourFloat = 15.0,
            latDeg = -33.87,
        )
        assertTrue(skyClear.elevationDeg > 0.0)
        assertTrue(skyClear.transmittance > 0.5)
        assertNotNull(skyClear.eastWestBias)

        val skyCloudy = HelioTwinEngine.skyTelemetry(
            solarKw = 0.8,
            pv1Kw = 0.4,
            pv2Kw = 0.4,
            calibratedPeakKw = 6.0,
            dayOfYear = 355,
            hourFloat = 12.0,
            latDeg = -33.87,
        )
        assertTrue(skyCloudy.isCloudyDip)
        assertTrue(skyCloudy.cloudCompensationBoostPct > 0)

        val block = FloorplanLayoutEngine.RoomBlock(
            areaId = "living",
            name = "Living",
            floorName = "Ground",
            floorLevel = 0,
            x = 0.1f,
            y = 0.1f,
            w = 0.4f,
            h = 0.4f,
            lightsOn = 0,
            lightsTotal = 2,
            tempC = 23.0,
            humidityPct = 50.0,
            watts = 0.0,
            occupied = true,
            wifiMeanRssiDbm = null,
            badgeText = "",
            heatFraction = 0.5f,
            windows = listOf(
                FloorplanLayoutEngine.WindowOpening(FloorplanLayoutEngine.WallEdge.TOP, 0.5f, 0.4f),
                FloorplanLayoutEngine.WindowOpening(FloorplanLayoutEngine.WallEdge.BOTTOM, 0.5f, 0.4f),
                FloorplanLayoutEngine.WindowOpening(FloorplanLayoutEngine.WallEdge.LEFT, 0.5f, 0.4f),
                FloorplanLayoutEngine.WindowOpening(FloorplanLayoutEngine.WallEdge.RIGHT, 0.5f, 0.4f),
            ),
        )
        val shafts = HelioTwinEngine.computeWindowSunShafts(listOf(block), skyClear, glareGuardedRoomIds = setOf("living"))
        assertTrue(shafts.isNotEmpty())
        assertTrue(shafts.all { it.isGlareGuarded && it.recommendedShadePct in 20..85 && it.quad.size == 4 })
    }

    @Test
    fun chameleonVeilStaysOffWhenDisabledAndFailsClosedWhenEnabled() {
        val disabled = ChameleonVeilPolicy.evaluate(
            ChameleonVeilPolicy.Input(featureEnabled = false, isWallTablet = true, hostingActive = true),
        )
        assertFalse(disabled.isVeiled)

        val veiled = ChameleonVeilPolicy.evaluate(
            ChameleonVeilPolicy.Input(featureEnabled = true, isWallTablet = true, ownerVerifiedProximity = false),
        )
        assertTrue(veiled.isVeiled)

        val unlocked = ChameleonVeilPolicy.evaluate(
            ChameleonVeilPolicy.Input(
                featureEnabled = true,
                isWallTablet = true,
                ownerVerifiedProximity = false,
                lastOwnerUnlockMs = 1_000L,
                nowMs = 60_000L,
            ),
        )
        assertFalse(unlocked.isVeiled)

        val doorbellOverridesUnlock = ChameleonVeilPolicy.evaluate(
            ChameleonVeilPolicy.Input(
                featureEnabled = true,
                isWallTablet = true,
                doorbellRinging = true,
                lastOwnerUnlockMs = 1_000L,
                nowMs = 60_000L,
            ),
        )
        assertTrue(doorbellOverridesUnlock.isVeiled)
    }

    @Test
    fun housePulsePrioritizesUrgentOverOpenEntryOverArrivingOverSurplus() {
        assertEquals(HousePulseEngine.State.CALM, HousePulseEngine.evaluate().state)
        assertEquals(HousePulseEngine.State.SURPLUS, HousePulseEngine.evaluate(hasFreeSolarSurplus = true).state)
        assertEquals(HousePulseEngine.State.ARRIVING, HousePulseEngine.evaluate(isSomeoneArrivingSoon = true, hasFreeSolarSurplus = true).state)
        assertEquals(HousePulseEngine.State.OPEN_ENTRY, HousePulseEngine.evaluate(hasOpenEntry = true, isSomeoneArrivingSoon = true).state)
        assertEquals(HousePulseEngine.State.ALERT, HousePulseEngine.evaluate(hasUrgentAlert = true, hasOpenEntry = true).state)
        assertEquals(HousePulseEngine.State.OPEN_ENTRY, HousePulseEngine.State.fromCode(3))
        assertNull(HouseRunwayEngine.evaluate(HouseRunwayEngine.RunwayInput("", 0L, nowMs = 100L)))
    }
}

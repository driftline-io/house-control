package com.houseconsole.app

import android.app.Application
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.AppConfigStore
import com.houseconsole.app.core.EnergyWatchConfig
import com.houseconsole.app.core.EnergyWatchDetector
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.LightScheduleRuntime
import com.houseconsole.app.core.ResolvedEnergyWatchState
import com.houseconsole.app.core.Secrets
import com.houseconsole.app.core.VacationConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Auth
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ui.DynamicSpotPricingCard
import com.houseconsole.app.ui.LocalHomeZone
import com.houseconsole.app.ui.PhaseFuseHeadroomCard
import com.houseconsole.app.ui.ScheduleTimelineCard
import com.houseconsole.app.ui.WcTheme
import com.houseconsole.app.ui.WcTokens
import com.houseconsole.core.ha.BatteryArbitrageSummary
import com.houseconsole.core.ha.BatteryPlanMode
import com.houseconsole.core.ha.CoreLightScheduler
import com.houseconsole.core.ha.DayEnergyCostSummary
import com.houseconsole.core.ha.FuseHeadroomSnapshot
import com.houseconsole.core.ha.GoodMomentEvaluation
import com.houseconsole.core.ha.LightScheduleLogEntry
import com.houseconsole.core.ha.LightScheduleRule
import com.houseconsole.core.ha.PhaseLoadLevel
import com.houseconsole.core.ha.PhaseLoadReading
import com.houseconsole.core.ha.ScheduleTimeKind
import com.houseconsole.core.ha.ScheduleTimeSpec
import com.houseconsole.core.ha.ScheduleTransitionSpec
import com.houseconsole.core.ha.SpotPriceSlot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp", application = Application::class)
class LightScheduleAndEnergyWatchUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun ent(
        id: String,
        state: String,
        attrs: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
        lastChangedSec: Double = 1_760_000_000.0,
    ): Entity = Entity(
        id = id,
        state = state,
        attrs = JsonObject(attrs),
        lastChanged = lastChangedSec,
    )

    private fun newRuntime(): Pair<LightScheduleRuntime, CoroutineScope> {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val secrets = Secrets(ctx)
        val store = AppConfigStore(ctx, secrets)
        val http = OkHttpClient()
        val auth = Auth(ctx, http, secrets, store)
        val ha = HaSocket(scope, http, auth, secrets = secrets)
        return LightScheduleRuntime(ha, scope) to scope
    }

    @Test
    fun energyWatchDetectorAutoDetectsPhasesSpotGasAndBatteryArbitrage() {
        val nowMs = 1_760_000_000_000L
        val nowSec = nowMs / 1000L
        val slot0 = buildJsonObject {
            put("start_ts", nowSec - 600L)
            put("duration_sec", 900)
            put("buy_eur_kwh", -0.02)
            put("sell_eur_kwh", 0.03)
            put("low_eur_kwh", -0.03)
            put("high_eur_kwh", 0.01)
        }
        val slot1 = buildJsonObject {
            put("start_ts", nowSec + 300L)
            put("duration_sec", 900)
            put("buy_eur_kwh", 0.08)
            put("sell_eur_kwh", 0.05)
        }
        val qMode0 = buildJsonObject {
            put("start_ts", nowSec - 600L)
            put("mode", "charge")
        }
        val entities = mapOf(
            "sensor.main_l1_current" to ent("sensor.main_l1_current", "19.5", mapOf("device_class" to JsonPrimitive("current")), lastChangedSec = (nowMs / 1000.0) - 30.0),
            "sensor.main_l2_current" to ent("sensor.main_l2_current", "12.0", mapOf("device_class" to JsonPrimitive("current")), lastChangedSec = (nowMs / 1000.0) - 30.0),
            "sensor.main_l3_current" to ent("sensor.main_l3_current", "-2.5", mapOf("device_class" to JsonPrimitive("current")), lastChangedSec = (nowMs / 1000.0) - 30.0),
            "sensor.main_l1_power" to ent("sensor.main_l1_power", "4.4", mapOf("device_class" to JsonPrimitive("power"), "unit_of_measurement" to JsonPrimitive("kW")), lastChangedSec = (nowMs / 1000.0) - 30.0),
            "sensor.nordpool_spot_price" to ent("sensor.nordpool_spot_price", "-0.02", mapOf("prices" to JsonArray(listOf(slot0, slot1)))),
            "sensor.home_gas_meter" to ent("sensor.home_gas_meter", "125.4", mapOf("device_class" to JsonPrimitive("gas")), lastChangedSec = nowSec.toDouble()),
            "sensor.fusewatch_battery_mode" to ent("sensor.fusewatch_battery_mode", "charge", mapOf("quarters" to JsonArray(listOf(qMode0)))),
            "sensor.grid_import_total" to ent("sensor.grid_import_total", "420.0", lastChangedSec = (nowSec - 7200).toDouble()),
        )

        val autoCfg = EnergyWatchDetector.autoDetect(EnergyWatchConfig(), entities)
        assertEquals(listOf("sensor.main_l1_current", "sensor.main_l2_current", "sensor.main_l3_current"), autoCfg.phaseCurrentEntities)
        assertEquals(listOf("sensor.main_l1_power"), autoCfg.phasePowerEntities)
        assertEquals("sensor.nordpool_spot_price", autoCfg.spotPriceEntity)
        assertEquals("sensor.home_gas_meter", autoCfg.gasMeterEntity)
        assertEquals("sensor.fusewatch_battery_mode", autoCfg.batteryModeEntity)

        val cfg = AppConfig(
            entities = EntityConfig(
                dailyGridImport = "sensor.grid_import_total",
                energyWatch = autoCfg.copy(mainFuseAmps = 25.0, limitAmps = 20.0, gasPricePerUnit = 1.40, carriedOverValue = 2.15),
            ),
        )
        val resolved = EnergyWatchDetector.evaluateAll(cfg, entities, ZoneId.of("UTC"), nowMs = nowMs - 600_000L)
        assertNotNull(resolved.fuseSnapshot)
        assertEquals(3, resolved.detectedPhaseCount)
        val fuseSnap = resolved.fuseSnapshot ?: error("Missing fuse snapshot")
        assertFalse(fuseSnap.stale)

        val freshEntities = entities.toMutableMap().apply {
            put("sensor.main_l1_current", ent("sensor.main_l1_current", "19.5", mapOf("device_class" to JsonPrimitive("current")), lastChangedSec = (nowMs / 1000.0) - 30.0))
            put("sensor.home_gas_meter", ent("sensor.home_gas_meter", "127.2", mapOf("device_class" to JsonPrimitive("gas")), lastChangedSec = nowSec.toDouble()))
        }
        val freshResolved = EnergyWatchDetector.evaluateAll(cfg, freshEntities, ZoneId.of("UTC"), nowMs = nowMs)
        val freshSnap = freshResolved.fuseSnapshot ?: error("Missing fresh snapshot")
        assertFalse(freshSnap.stale)
        assertEquals(4400.0, freshSnap.phases.first().watt ?: 0.0, 0.5)
        assertTrue(freshSnap.phases[2].feedingToGrid)

        assertTrue(freshResolved.goodMoment?.isGoodNow == true)
        assertTrue(freshResolved.goodMoment?.carChargeNow == true)
        assertEquals(2.15, freshResolved.batteryArbitrage?.carriedOverValue ?: 0.0, 0.001)
        assertTrue(freshResolved.dayCostSummary?.approximate == true)
        assertEquals(1.8, freshResolved.gasUsedToday ?: 0.0, 0.05)

        // Verify 5-minute staleness guard triggers when newest phase reading is > 5 min old
        val staleEntities = entities.toMutableMap().apply {
            put("sensor.main_l1_current", ent("sensor.main_l1_current", "10.0", mapOf("device_class" to JsonPrimitive("current")), lastChangedSec = (nowMs / 1000.0) - 360.0))
            put("sensor.main_l2_current", ent("sensor.main_l2_current", "8.0", mapOf("device_class" to JsonPrimitive("current")), lastChangedSec = (nowMs / 1000.0) - 360.0))
            put("sensor.main_l3_current", ent("sensor.main_l3_current", "2.0", mapOf("device_class" to JsonPrimitive("current")), lastChangedSec = (nowMs / 1000.0) - 360.0))
            put("sensor.main_l1_power", ent("sensor.main_l1_power", "2.2", mapOf("device_class" to JsonPrimitive("power"), "unit_of_measurement" to JsonPrimitive("kW")), lastChangedSec = (nowMs / 1000.0) - 360.0))
        }
        val staleSnap = EnergyWatchDetector.evaluateAll(cfg, staleEntities, ZoneId.of("UTC"), nowMs = nowMs).fuseSnapshot
        assertTrue(staleSnap?.stale == true)
    }

    @Test
    fun lightScheduleRuntimeFiltersGroupsLogsShadowRunsAndRestoresVacationBaseline() = runBlocking {
        val (runtime, scope) = newRuntime()
        try {
            val entities = mapOf(
                "light.kitchen_spot" to ent("light.kitchen_spot", "on", mapOf("brightness" to JsonPrimitive(180), "color_temp_kelvin" to JsonPrimitive(3200), "min_color_temp_kelvin" to JsonPrimitive(2200), "max_color_temp_kelvin" to JsonPrimitive(4500), "supported_features" to JsonPrimitive(32))),
                "light.hall_group" to ent("light.hall_group", "on", mapOf("entity_id" to JsonArray(listOf(JsonPrimitive("light.kitchen_spot"))))),
                "light.porch_switch_wrap" to ent("light.porch_switch_wrap", "off", mapOf("platform" to JsonPrimitive("switch_as_x"))),
                "light.bedroom_lamp" to ent("light.bedroom_lamp", "off"),
            )
            val areas = listOf(Area("kitchen", "Kitchen", "Ground"), Area("bedroom", "Bedroom", "Upstairs"))
            val areaOf = mapOf("light.kitchen_spot" to "kitchen", "light.bedroom_lamp" to "bedroom")

            val cands = runtime.buildCandidates(entities, areaOf)
            val groundOnly = CoreLightScheduler.resolveTargetEntities(
                LightScheduleRule(id = "r1", name = "Kitchen Shadow", floorIds = listOf("Ground")),
                cands,
                runtime.floorMapFromAreas(areas),
            )
            assertEquals(listOf("light.kitchen_spot"), groundOnly.map { it.entityId })

            // Shadow mode logs dry-run output cleanly without mutating live HA
            val shadowRule = LightScheduleRule(id = "r1", name = "Kitchen Shadow", floorIds = listOf("Ground"), shadowMode = true)
            runtime.executeSchedule(shadowRule, "on", entities, areas, areaOf, nowMs = 1_760_000_000_000L)
            assertEquals(1, runtime.logs.value.size)
            assertTrue(runtime.logs.value.first().shadowOnly)
            assertTrue(runtime.logs.value.first().detail.contains("Shadow on (1 light)"))

            // Rescue cancellation on explicit light service call
            runtime.onOutgoingLightService("light", "turn_on", listOf("light.kitchen_spot"), setOf("brightness_pct"))

            // Vacation baseline snapshot & exact restore calls
            runtime.captureVacationBaseline(listOf("light.kitchen_spot", "light.bedroom_lamp"), entities)
            val restoreCalls = runtime.restoreVacationBaselineCalls()
            assertEquals(2, restoreCalls.size)
            val kCall = restoreCalls.first { it.entityId == "light.kitchen_spot" }
            val bCall = restoreCalls.first { it.entityId == "light.bedroom_lamp" }
            assertEquals("turn_on", kCall.service)
            assertEquals(71, (kCall.data["brightness_pct"] as? JsonPrimitive)?.content?.toInt())
            assertEquals(3200, (kCall.data["color_temp_kelvin"] as? JsonPrimitive)?.content?.toInt())
            assertEquals("turn_off", bCall.service)
            assertTrue(runtime.restoreVacationBaselineCalls().isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun vacationConfigJitterBackwardCompatibilityAndJsonRoundTrip() {
        val legacyJson = """{"enabled":true,"autoAfterHours":12,"areaIds":["living"],"activeFromHour":18,"activeUntilHour":22}"""
        val json = Json { ignoreUnknownKeys = true }
        val decoded = json.decodeFromString(VacationConfig.serializer(), legacyJson)
        assertEquals(15, decoded.jitterMinutes)

        val dayA = CoreLightScheduler.deterministicDailyJitterMin("living", "2026-10-10", decoded.jitterMinutes)
        val dayB = CoreLightScheduler.deterministicDailyJitterMin("living", "2026-10-11", decoded.jitterMinutes)
        assertTrue(dayA in -15..15)
        assertTrue(dayB in -15..15)
        assertEquals(dayA, CoreLightScheduler.deterministicDailyJitterMin("living", "2026-10-10", decoded.jitterMinutes))
        val (jitStart, jitEnd) = CoreLightScheduler.applyPairedVacationJitter(18 * 60, 23 * 60, decoded.jitterMinutes, "living", "2026-10-10")
        assertTrue(jitEnd >= jitStart + 10)
    }

    @Test
    fun scheduleTimelineAndEnergyWatchCardsRenderAndRespondToUserActions() {
        val todayDow = (ZonedDateTime.now(ZoneId.of("UTC")).dayOfWeek.value - 1) % 7
        val sched1 = LightScheduleRule(
            id = "s1",
            name = "Evening Downstairs",
            days = listOf(todayDow),
            start = ScheduleTimeSpec(ScheduleTimeKind.SUNSET, sunOffsetMin = -15),
            autoOff = ScheduleTimeSpec(ScheduleTimeKind.FIXED, hour = 23, minute = 0),
            floorIds = listOf("Ground"),
            transition = ScheduleTransitionSpec(smooth = true, durationSec = 300),
            rescueEnabled = true,
            shadowMode = true,
            skipMode = LightScheduleRule.SKIP_OFF_ONLY,
        )
        val sched2 = LightScheduleRule(
            id = "s2",
            name = "Kitchen Late Glow",
            days = listOf(todayDow),
            start = ScheduleTimeSpec(ScheduleTimeKind.FIXED, hour = 19, minute = 0),
            autoOff = ScheduleTimeSpec(ScheduleTimeKind.FIXED, hour = 22, minute = 30),
            areaIds = listOf("kitchen"),
        )
        val entities = mapOf(
            "sun.sun" to ent("sun.sun", "below_horizon", mapOf("next_rising" to JsonPrimitive("2026-10-10T06:15:00Z"), "next_setting" to JsonPrimitive("2026-10-10T18:45:00Z"))),
            "light.kitchen" to ent("light.kitchen", "on"),
        )
        val areas = listOf(Area("kitchen", "Kitchen", "Ground"))
        val areaOf = mapOf("light.kitchen" to "kitchen")

        var savedConfig: EnergyWatchConfig? = null
        var ranScheduleId: String? = null
        var openedNewEditor = false
        val watchState = ResolvedEnergyWatchState(
            fuseSnapshot = FuseHeadroomSnapshot(
                phases = listOf(
                    PhaseLoadReading("L1", amp = 18.0, watt = 4140.0, level = PhaseLoadLevel.TIGHT),
                    PhaseLoadReading("L2", amp = 12.0, watt = 2760.0, level = PhaseLoadLevel.ROOM),
                    PhaseLoadReading("L3", amp = 2.0, watt = -460.0, feedingToGrid = true, level = PhaseLoadLevel.ROOM),
                ),
                fuseAmps = 25.0,
                limitAmps = 20.0,
                guarded = true,
                stale = false,
                summary = "2.0 A headroom remaining",
            ),
            spotSlots = listOf(
                SpotPriceSlot(1_760_000_000L, 900, buyPerKwh = 0.04, sellPerKwh = 0.02, solarBatteryShare = 0.35, batteryMode = BatteryPlanMode.CHARGE),
                SpotPriceSlot(1_760_000_900L, 900, buyPerKwh = 0.28, isForecast = true, lowForecastPerKwh = 0.22, highForecastPerKwh = 0.34, batteryMode = BatteryPlanMode.HOLD),
            ),
            goodMoment = GoodMomentEvaluation(
                isGoodNow = true,
                carChargeNow = true,
                available = true,
                currentPricePerKwh = 0.04,
                reason = "Low wholesale slot active",
            ),
            dayCostSummary = DayEnergyCostSummary(
                electricityUsageCost = 2.15,
                feedInCredit = 0.20,
                gasCost = 6.30,
                totalCost = 8.25,
                approximate = true,
                uncertainReason = "missing span",
            ),
            gasUsedToday = 4.5,
            gasCostToday = 6.30,
            batteryArbitrage = BatteryArbitrageSummary(
                currentMode = BatteryPlanMode.CHARGE,
                carriedOverValue = 1.85,
                statusText = "Charge now · cheapest window",
            ),
        )

        rule.setContent {
            WcTheme(WcTokens.Light) {
                CompositionLocalProvider(LocalHomeZone provides ZoneId.of("UTC")) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier.verticalScroll(rememberScrollState()),
                    ) {
                        ScheduleTimelineCard(
                            schedules = listOf(sched1, sched2),
                            logs = listOf(LightScheduleLogEntry(1_760_000_000_000L, "s1", "Evening Downstairs", "on", listOf("light.kitchen"), true, "Shadow on (1 light)")),
                            entities = entities,
                            areas = areas,
                            areaOf = areaOf,
                            vacation = VacationConfig(enabled = true, jitterMinutes = 15),
                            onSaveSchedule = { openedNewEditor = true },
                            onDeleteSchedule = {},
                            onRunSchedule = { r, _ -> ranScheduleId = r.id },
                        )
                        PhaseFuseHeadroomCard(
                            watchState = watchState,
                            ewConfig = EnergyWatchConfig(mainFuseAmps = 25.0),
                            currencySymbol = "$",
                            onSaveConfig = { savedConfig = it },
                        )
                        DynamicSpotPricingCard(
                            watchState = watchState,
                            currencySymbol = "$",
                        )
                    }
                }
            }
        }

        rule.onNodeWithText("24-hour Lighting Timeline").assertIsDisplayed()
        rule.onNodeWithText("Evening Downstairs").assertIsDisplayed()
        rule.onNodeWithText("DRY-RUN").assertIsDisplayed()
        rule.onNodeWithText("SKIP OFF").assertIsDisplayed()
        rule.onNodeWithText("1 schedule overlap detected").assertIsDisplayed()

        rule.onNodeWithText("Dry Test").performClick()
        rule.runOnIdle { assertEquals("s1", ranScheduleId) }

        rule.onNodeWithText("Schedule").performClick()
        rule.onNodeWithText("Edit Light Schedule").assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        rule.runOnIdle { assertTrue(openedNewEditor) }

        rule.onNodeWithText("Phase Load & Main Fuse").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("L1 · 18.0 A").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("L3 · 2.0 A · Feeding grid").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Gas today: 4.50 m³ ($6.30)").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Approximate (missing span)").performScrollTo().assertIsDisplayed()

        rule.onNodeWithContentDescription("Configure Energy Watch").performScrollTo().performClick()
        rule.onNodeWithText("Fuse & Dynamic Pricing").assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        rule.runOnIdle { assertEquals(25.0, savedConfig?.mainFuseAmps ?: 0.0, 0.01) }

        rule.onNodeWithText("Spot Pricing & Good Moments").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Good Moment · On").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("EV Charge Now ✓").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Charge now · cheapest window").performScrollTo().assertIsDisplayed()
        assertNull(CoreLightScheduler.resolveTargetEntities(sched1, emptyList(), emptyMap()).firstOrNull())
    }
}

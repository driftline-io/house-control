package com.houseconsole.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.CommandReceipt
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.ReceiptStatus
import com.houseconsole.app.media.MusicAssistantClient
import com.houseconsole.app.ui.BedtimeQuietCheckDialog
import com.houseconsole.app.ui.CommandReceiptTray
import com.houseconsole.app.ui.ComfortProfilesCard
import com.houseconsole.app.ui.FadePreviewArcBadge
import com.houseconsole.app.ui.FirstWeekChecklistCard
import com.houseconsole.app.ui.GlanceTuningToggleBar
import com.houseconsole.app.ui.HorizonSunArcControl
import com.houseconsole.app.ui.LocalMotionLevel
import com.houseconsole.app.ui.LocalWc
import com.houseconsole.app.ui.MeasuredProofAndUtilityCard
import com.houseconsole.app.ui.MotionLevel
import com.houseconsole.app.ui.OpenWindowHoldBanner
import com.houseconsole.app.ui.PlainExplainerButton
import com.houseconsole.app.ui.PrintableHandoverPacketDialog
import com.houseconsole.app.ui.RetroRadioDialView
import com.houseconsole.app.ui.SampleHomePreviewDialog
import com.houseconsole.app.ui.SurplusArbiterCard
import com.houseconsole.app.ui.WallReadabilityPreviewCard
import com.houseconsole.app.ui.WcTokens
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth
import com.houseconsole.core.ha.CoreEnergyProtection
import com.houseconsole.core.ha.CoreReliabilityAndRules
import com.houseconsole.core.ha.MeasuredBillImpactEngine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 12-screen deterministic Compose semantic snapshot regression test (#25).
 * Covers Light, Dark, 1.3x large font, and MotionLevel.STILL.
 * Run with `-DupdateGoldens=true` to regenerate `app/src/test/resources/golden_ui_snapshots.json`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class GoldenUiSnapshotRegressionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val prettyJson = Json { prettyPrint = true }

    private val goldenFile: File
        get() {
            val cwd = File(System.getProperty("user.dir") ?: ".")
            val candidates = listOf(
                File(cwd, "src/test/resources/golden_ui_snapshots.json"),
                File(cwd, "app/src/test/resources/golden_ui_snapshots.json"),
            )
            return candidates.firstOrNull { it.parentFile?.exists() == true || it.exists() } ?: candidates.first()
        }

    @Composable
    private fun Harness(
        dark: Boolean = false,
        fontScale: Float = 1.0f,
        motionLevel: MotionLevel = MotionLevel.FULL,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalWc provides if (dark) WcTokens.Dark else WcTokens.Light,
            LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            LocalMotionLevel provides motionLevel,
        ) {
            content()
        }
    }

    private fun collectNodes(node: SemanticsNode, out: MutableList<String>) {
        val texts = node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
        val descs = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        val clickable = node.config.getOrNull(SemanticsActions.OnClick) != null
        val selected = node.config.getOrNull(SemanticsProperties.Selected)
        val toggle = node.config.getOrNull(SemanticsProperties.ToggleableState)?.name
        if (texts.isNotEmpty() || descs.isNotEmpty()) {
            val flags = buildList {
                if (clickable) add("click")
                if (selected == true) add("sel")
                if (toggle != null) add("tog=$toggle")
            }.joinToString(",")
            val label = (texts + descs.map { "[$it]" }).joinToString(" | ").replace(Regex("\\s+"), " ").trim()
            if (label.isNotEmpty()) {
                out += if (flags.isEmpty()) label else "$label {$flags}"
            }
        }
        node.children.forEach { collectNodes(it, out) }
    }

    private fun captureTree(
        dark: Boolean = false,
        fontScale: Float = 1.0f,
        motionLevel: MotionLevel = MotionLevel.FULL,
        manualClock: Boolean = false,
        content: @Composable () -> Unit,
    ): JsonArray {
        if (manualClock) composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Harness(dark = dark, fontScale = fontScale, motionLevel = motionLevel, content = content)
        }
        if (manualClock) {
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(160L)
        } else {
            composeRule.waitForIdle()
        }
        val entries = mutableListOf<String>()
        val roots = composeRule.onAllNodes(isRoot(), useUnmergedTree = false).fetchSemanticsNodes()
        roots.forEach { collectNodes(it, entries) }
        return buildJsonArray {
            entries.distinct().forEach { add(JsonPrimitive(it)) }
        }
    }

    private fun assertGolden(name: String, snapshot: JsonArray) {
        assertTrue("Snapshot '$name' should contain visible nodes", snapshot.isNotEmpty())
        val f = goldenFile
        if (System.getProperty("updateGoldens") == "true" || System.getenv("UPDATE_GOLDENS") == "1") {
            f.parentFile?.mkdirs()
            val existing = if (f.exists()) {
                prettyJson.parseToJsonElement(f.readText()).jsonObject.toMutableMap()
            } else linkedMapOf()
            existing[name] = snapshot
            val sorted = JsonObject(existing.toSortedMap())
            f.writeText(prettyJson.encodeToString(sorted) + "\n")
            return
        }
        assertTrue("Golden file missing at ${f.absolutePath}; run with -DupdateGoldens=true", f.exists())
        val goldens = Json.parseToJsonElement(f.readText()).jsonObject
        val expected = goldens[name]
            ?: error("Missing golden entry '$name' in ${f.absolutePath}")
        assertEquals("Golden snapshot mismatch for '$name'", expected, snapshot)
    }

    @Test fun g01_sample_home_light() = assertGolden("sample_home_light", captureTree(dark = false) { SampleHomePreviewDialog {} })
    @Test fun g02_sample_home_dark() = assertGolden("sample_home_dark", captureTree(dark = true) { SampleHomePreviewDialog {} })

    @Test fun g03_energy_glance_light() = assertGolden("energy_glance_light", captureTree(dark = false) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GlanceTuningToggleBar(isTuning = false, onToggle = {})
            PlainExplainerButton("Free Solar Scheduler", "Uses spare daytime solar before exporting.")
            SurplusArbiterCard(
                config = CoreEnergyArbiterAndPvHealth.ArbiterConfig(enabled = true),
                runtime = CoreEnergyArbiterAndPvHealth.ArbiterRuntimeState(),
                batteryRefused = false,
                isAdmin = true,
                isTuning = false,
                onUpdateConfig = {},
            )
        }
    })

    @Test fun g04_energy_proof_tuning_dark() = assertGolden("energy_proof_tuning_dark", captureTree(dark = true) {
        val samples = (1..7).map { d ->
            MeasuredBillImpactEngine.DailyMeterSample("2026-12-0$d", 4.0, 6.0, 8.0, 0.45, 0.18, 0.08, shiftedKwh = 2.0)
        }
        MeasuredProofAndUtilityCard(
            currencySymbol = "$",
            residentNames = listOf("Sam", "Alex"),
            monthlyBillEstimate = 180.0,
            dailySamples = samples,
            isAdmin = false,
        )
    })

    @Test fun g05_first_week_admin_light() = assertGolden("first_week_admin_light", captureTree(dark = false) {
        FirstWeekChecklistCard(onGo = {}, hasSolar = true, hasClimate = true, isAdminOverride = true)
    })

    @Test fun g06_first_week_member_dark_130() = assertGolden("first_week_member_dark_130", captureTree(dark = true, fontScale = 1.3f) {
        FirstWeekChecklistCard(onGo = {}, hasSolar = false, hasClimate = true, isAdminOverride = false)
    })

    @Test fun g07_command_receipt_tray_light() = assertGolden("command_receipt_tray_light", captureTree(dark = false) {
        val receipts = listOf(
            CommandReceipt("r1", "light.kitchen", "light", "turn_on", "Kitchen light", ReceiptStatus.CONFIRMED),
            CommandReceipt("r2", "cover.blind", "cover", "open_cover", "Study blind", ReceiptStatus.WAITING),
            CommandReceipt("r3", "lock.front", "lock", "unlock", "Front Door", ReceiptStatus.FAILED, error = "Refused"),
        )
        CommandReceiptTray(receipts = receipts, onUndo = {}, onRetry = {}, onDismiss = {})
    })

    @Test fun g08_comfort_and_ownership_dark() = assertGolden("comfort_and_ownership_dark", captureTree(dark = true) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OpenWindowHoldBanner(
                holds = listOf(CoreEnergyProtection.ShedHold("climate.living", "window", previousMode = "cool", heldSinceMs = 100L)),
                onRelease = {},
            )
            ComfortProfilesCard(
                profiles = CoreReliabilityAndRules.defaultComfortProfiles(),
                activeProfileId = "home",
                onApplyProfile = {},
            )
        }
    })

    @Test fun g09_bedtime_quiet_light_130() = assertGolden("bedtime_quiet_light_130", captureTree(dark = false, fontScale = 1.3f) {
        BedtimeQuietCheckDialog(
            areas = listOf(Area("kids", "Kids Bedroom", null), Area("living", "Living Room", null)),
            entities = mapOf(
                "light.kids_lamp" to Entity("light.kids_lamp", "on", buildJsonObject { put("brightness", 200) }, 0.0),
            ),
            areaOf = mapOf("light.kids_lamp" to "kids"),
            onDismiss = {},
        )
    })

    @Test fun g10_handover_sheet_light() = assertGolden("handover_sheet_light", captureTree(dark = false) {
        PrintableHandoverPacketDialog("Oakridge House", "Oakridge-Guest", "sunny-trail-42", onDismiss = {})
    })

    @Test fun g11_wall_readability_dark_130() = assertGolden("wall_readability_dark_130", captureTree(dark = true, fontScale = 1.3f) {
        WallReadabilityPreviewCard(AppConfig(dimScheduleEnabled = true))
    })

    @Test fun g12_tactile_craft_still() = assertGolden("tactile_craft_still", captureTree(dark = false, motionLevel = MotionLevel.STILL) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Motion STILL preview")
            HorizonSunArcControl(hourFloat = 18.5, onScrubHour = {}, onCommitHour = {})
            FadePreviewArcBadge(fadeSec = 10, targetPct = 60, targetKelvin = 2700, triggerKey = 1)
            RetroRadioDialView(
                stations = listOf(
                    MusicAssistantClient.MaLibraryItem(key = "s1", uri = "library://radio/1", kind = "radio", itemId = "1", provider = "radio", title = "Jazz FM"),
                    MusicAssistantClient.MaLibraryItem(key = "s2", uri = "library://radio/2", kind = "radio", itemId = "2", provider = "radio", title = "Calm Piano"),
                ),
                selectedIndex = 1,
                onTune = { _, _ -> },
            )
        }
    })

    @Test fun g13_easy_read_hold_still() = assertGolden("easy_read_hold_still", captureTree(dark = false, fontScale = 1.3f, motionLevel = MotionLevel.STILL) {
        com.houseconsole.app.ui.EasyReadHoldOffButton("All Lights OFF", WcTokens.Amber, isSenior = true, onConfirmed = {})
    })

    @Test fun g14_wall_readability_still_light() = assertGolden("wall_readability_still_light", captureTree(dark = false, motionLevel = MotionLevel.STILL) {
        WallReadabilityPreviewCard(AppConfig(dimScheduleEnabled = false))
    })

    @Config(qualifiers = "w1024dp-h768dp-xhdpi")
    @Test fun g15_first_week_tablet_light() = assertGolden("first_week_tablet_light", captureTree(dark = false) {
        FirstWeekChecklistCard(onGo = {}, hasSolar = true, hasClimate = true, isAdminOverride = true)
    })
}

package com.houseconsole.app

import com.houseconsole.app.ui.MdiIcons
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MdiIconsCoverageTest {

    @Test
    fun allCriticalAndUiIconsExistInMdiIconsAndParseCleanly() {
        val requiredIcons = listOf(
            "chevron-up", "check", "shield-check", "shield-alert-outline",
            "battery-alert", "battery-low", "gate-open", "lock-open-outline",
            "cart-outline", "waveform", "video-outline", "phone-in-talk",
            "home-export-outline", "weather-hazy", "weather-sunny-alert", "clear-night",
            "walk", "car-electric", "package-variant-closed", "paw",
        )
        for (icon in requiredIcons) {
            assertTrue("Missing MDI icon: $icon", MdiIcons.has(icon))
            assertNotNull("Failed to parse SVG path for $icon", MdiIcons.of(icon))
        }

        // Also scan every literal MdiIcon("...") and Chip("...", ...) across src/main/java
        val srcRoot = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
        ).firstOrNull { it.isDirectory }
        assertNotNull("src/main/java root should exist during test run", srcRoot)

        val mdiCallRe = Regex("""\b(?:MdiIcon|Chip)\s*\(\s*"([a-z][a-z0-9]*(?:-[a-z0-9]+)*)"""")
        val missing = mutableSetOf<String>()
        srcRoot!!.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "MdiIcons.kt" }
            .forEach { file ->
                val text = file.readText()
                for (m in mdiCallRe.findAll(text)) {
                    val name = m.groupValues[1]
                    if (!MdiIcons.has(name)) {
                        missing += "$name (${file.name})"
                    }
                }
            }
        assertTrue("Unresolved MdiIcon/Chip literals found: $missing", missing.isEmpty())
    }
}

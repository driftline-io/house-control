package com.houseconsole.app

import com.houseconsole.app.core.HomeModuleAvailability
import com.houseconsole.app.core.LocalizationStrings
import com.houseconsole.app.core.ModuleVisibilityPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class PaddockFeaturesTest {

    @Test
    fun moduleVisibility_autoHidesEmptyOptionalModules() {
        val tabs = listOf("overview", "areas", "lights", "cars", "cameras", "energy", "settings")
        val avail = HomeModuleAvailability(hasLights = true, hasEnergy = true, hasCars = false, hasCameras = false)
        assertEquals(
            listOf("overview", "areas", "lights", "energy", "settings"),
            ModuleVisibilityPolicy.visibleTabs(autoHideEnabled = true, availability = avail, candidateTabs = tabs),
        )
        assertEquals(
            tabs,
            ModuleVisibilityPolicy.visibleTabs(autoHideEnabled = false, availability = avail, candidateTabs = tabs),
        )
    }

    @Test
    fun localizationStrings_supportsNineLanguagesWithEnglishFallback() {
        assertEquals(9, LocalizationStrings.SUPPORTED_LOCALES.size)
        assertEquals("Accueil", LocalizationStrings.t("home", "fr-FR"))
        assertEquals("Einstellungen", LocalizationStrings.t("settings", "de"))
        assertEquals("ホーム", LocalizationStrings.t("home", "ja"))
        assertEquals("Home", LocalizationStrings.t("home", "xx")) // fallback to en
        assertEquals("unknown_key", LocalizationStrings.t("unknown_key", "es"))
    }
}

package com.houseconsole.app.core

/**
 * #3 "Only Show What You Have" — automatically hides optional dashboard modules when no matching
 * entities are present so first-run dashboards stay clean and uncluttered.
 */
data class HomeModuleAvailability(
    val hasLights: Boolean = false,
    val hasClimate: Boolean = false,
    val hasCameras: Boolean = false,
    val hasEnergy: Boolean = false,
    val hasMedia: Boolean = false,
    val hasCars: Boolean = false,
    val hasSecurity: Boolean = false,
    val hasNetwork: Boolean = false,
    val hasFamily: Boolean = false,
)

object ModuleVisibilityPolicy {
    val ALWAYS_VISIBLE_TABS = setOf("overview", "areas", "settings")

    fun visibleTabs(
        autoHideEnabled: Boolean,
        availability: HomeModuleAvailability,
        candidateTabs: List<String>,
    ): List<String> {
        if (!autoHideEnabled) return candidateTabs
        return candidateTabs.filter { tab ->
            when (tab.lowercase()) {
                in ALWAYS_VISIBLE_TABS -> true
                "lights" -> availability.hasLights
                "climate" -> availability.hasClimate
                "cameras" -> availability.hasCameras
                "energy" -> availability.hasEnergy
                "media" -> availability.hasMedia
                "cars", "vehicles" -> availability.hasCars
                "security", "alarm" -> availability.hasSecurity
                "network" -> availability.hasNetwork
                "family" -> availability.hasFamily
                else -> true
            }
        }
    }
}

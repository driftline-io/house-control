package com.houseconsole.app.core

/**
 * #1.5 In-App Auto-Discovery & Config Validator (Kotlin port of `tools/discover_and_validate.py`).
 * Scans Home Assistant entities and proposes starter mappings with confidence scores.
 */
data class DiscoveredMapping(
    val field: String,
    val entityId: String,
    val confidence: Float, // 0..1
    val reason: String,
)

data class DiscoveryDraft(
    val mappings: List<DiscoveredMapping>,
    val moduleAvailability: HomeModuleAvailability,
    val detectedLocale: String,
)

object HaAutoDiscovery {
    fun discover(entityIds: Collection<String>, deviceLocale: String = "en"): DiscoveryDraft {
        val byDomain = entityIds
            .filter { '.' in it }
            .groupBy { it.substringBefore('.').lowercase() }

        fun pick(field: String, domain: String, keywords: List<String>): DiscoveredMapping? {
            val list = byDomain[domain].orEmpty()
            if (list.isEmpty()) return null
            val hit = list.firstOrNull { eid -> keywords.any { kw -> eid.lowercase().contains(kw) } }
            return if (hit != null) {
                DiscoveredMapping(field, hit, 0.9f, "Matched keyword in $domain")
            } else {
                DiscoveredMapping(field, list.first(), 0.55f, "First available $domain")
            }
        }

        val mappings = listOfNotNull(
            pick("doorbellCamera", "camera", listOf("doorbell", "front", "porch")),
            pick("doorbellTrigger", "binary_sensor", listOf("doorbell", "ring", "chime")),
            pick("doorbellOpenerEntity", "lock", listOf("front", "entry", "door")),
            pick("weatherEntity", "weather", emptyList()),
            pick("solarPower", "sensor", listOf("solar", "pv")),
            pick("batterySoc", "sensor", listOf("battery_soc", "battery_level", "soc")),
            pick("gridImport", "sensor", listOf("grid_import", "grid_power")),
            pick("alarmPanel", "alarm_control_panel", emptyList()),
            pick("vacuumEntity", "vacuum", emptyList()),
        )

        val avail = HomeModuleAvailability(
            hasLights = !byDomain["light"].isNullOrEmpty(),
            hasClimate = !byDomain["climate"].isNullOrEmpty(),
            hasCameras = !byDomain["camera"].isNullOrEmpty(),
            hasEnergy = mappings.any { it.field in setOf("solarPower", "batterySoc", "gridImport") },
            hasMedia = !byDomain["media_player"].isNullOrEmpty(),
            hasCars = entityIds.any { it.lowercase().contains("tesla") || it.lowercase().contains("ev_") },
            hasSecurity = !byDomain["alarm_control_panel"].isNullOrEmpty() || !byDomain["lock"].isNullOrEmpty(),
            hasNetwork = entityIds.any { it.lowercase().contains("router") || it.lowercase().contains("unifi") || it.lowercase().contains("wan") },
            hasFamily = !byDomain["person"].isNullOrEmpty(),
        )

        val lang = deviceLocale.trim().lowercase().substringBefore('-').substringBefore('_')
        val supported = if (lang in LocalizationStrings.SUPPORTED_LOCALES) lang else "en"
        return DiscoveryDraft(mappings, avail, supported)
    }

    /** Returns referenced entity IDs that no longer exist in Home Assistant. */
    fun missingEntities(referenced: Collection<String>, liveEntityIds: Set<String>): List<String> =
        referenced.filter { it.isNotBlank() && it !in liveEntityIds }.sorted()
}

package com.houseconsole.wear.core

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Shared Wearable Data Layer paths & keys matching `:app`'s `WearSyncContract`. */
object WearSyncContract {
    const val PATH_CREDENTIALS_MSG = "/house/credentials"
    const val PATH_CREDENTIALS_DATA = "/house/credentials_state"
    const val PATH_GLANCE_DATA = "/house/glance"
    const val PATH_REQUEST_SYNC = "/house/request_sync"
    const val PATH_DOORBELL_MSG = "/house/doorbell"
    const val KEY_PAYLOAD = "payload_json"
    const val KEY_TIMESTAMP = "ts"
    const val HA_CONFIG_STORAGE_URL_PATH = "house-console-config"
}

@Serializable
data class WearDoorbellAlert(
    val timestampMs: Long = 0L,
    val cameraName: String = "Front Door",
    val quickReplies: List<String> = emptyList(),
    val speakerEntityId: String = "",
    val porchLightId: String = "",
)

@Serializable
data class WearCredentialPayload(
    val homeName: String = "",
    val haLocalUrl: String = "",
    val haRemoteUrl: String = "",
    val authMode: String = "token",
    val oauthClientId: String = "",
    val llatToken: String = "",
    val refreshToken: String = "",
    val accessToken: String = "",
    val issuedAtMs: Long = 0L,
    val signedOut: Boolean = false,
)

@Serializable
data class WearGlanceSnapshot(
    val homeName: String = "Home",
    val updatedAtMs: Long = 0L,
    val isOnline: Boolean = false,
    val lightsOn: Int = 0,
    val lightsTotal: Int = 0,
    val indoorTempC: Double? = null,
    val weatherTempC: Double? = null,
    val weatherCondition: String? = null,
    val primaryLockId: String? = null,
    val primaryLockName: String? = null,
    val primaryLockLocked: Boolean? = null,
    val alarmState: String? = null,
    val solarKw: Double? = null,
    val loadKw: Double? = null,
    val batterySoc: Double? = null,
    val batteryKw: Double? = null,
    val gridKw: Double? = null,
    val freePower: Boolean = false,
    val evName: String? = null,
    val evBatteryPct: Double? = null,
    val evRangeKm: Double? = null,
    val evState: String? = null,
    val peopleHomeCount: Int = 0,
    val isRestricted: Boolean = false,
    val pulseCode: Int = 0,
)

@Serializable
data class WearConnectionConfig(
    val homeName: String = "",
    val haLocalUrl: String = "",
    val haRemoteUrl: String = "",
    val authMode: String = "token",
    val oauthClientId: String = "",
    val syncedFromPhone: Boolean = false,
    val lastSyncedAtMs: Long = 0L,
) {
    val hasHaUrl: Boolean get() = haLocalUrl.isNotBlank() || haRemoteUrl.isNotBlank()
    val haAuthBase: String get() = haRemoteUrl.ifBlank { haLocalUrl }
}

/** Minimal shared-config schema decoded from Home Assistant's `house-console-config` Lovelace document. */
@Serializable
data class WearSharedEvConfig(
    val name: String = "",
    val prefix: String = "",
    val batteryLevel: String = "",
    val range: String = "",
    val charging: String = "",
    val power: String = "",
    val cable: String = "",
    val location: String = "",
    val lock: String = "",
    val insideTemp: String = "",
    val climate: String = "",
)

@Serializable
data class WearSharedFamilyLocatorConfig(
    val hiddenPersonIds: List<String> = emptyList(),
    val pausedMembers: Map<String, Long> = emptyMap(),
)

@Serializable
data class WearUserAccessPolicy(
    val userId: String = "",
    val displayName: String = "",
    val enabled: Boolean = true,
    val allowedTabs: List<String> = emptyList(),
    val allowedSubViews: List<String> = emptyList(),
    val allowedAreaIds: List<String> = emptyList(),
    val allowedEntitiesByArea: Map<String, List<String>> = emptyMap(),
    val uiMode: String = "",
    val hideExactGps: Boolean = false,
    val expiresAtMs: Long = 0L,
    val schemaVersion: Int = 1,
)

@Serializable
data class WearSavedScene(
    val id: String = "",
    val name: String = "",
    val areaId: String? = null,
)

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
data class WearSharedTimer(
    val id: String = "",
    val label: String = "",
    @kotlinx.serialization.json.JsonNames("endsAtMs")
    val endEpochMs: Long = 0L,
    val durationSec: Long = 0L,
)

@Serializable
data class WearSharedEntityConfig(
    val pvPower: String = "",
    val loadPower: String = "",
    val batteryPower: String = "",
    val gridImportPower: String = "",
    val gridExportPower: String = "",
    val batterySoc: String = "",
    val evs: List<WearSharedEvConfig> = emptyList(),
    val evName: String = "",
    val evPrefix: String = "",
    val evBatteryLevel: String = "",
    val evRange: String = "",
    val evCharging: String = "",
    val evPower: String = "",
    val evCable: String = "",
    val evLocation: String = "",
    val evLock: String = "",
    val evInsideTemp: String = "",
    val evClimate: String = "",
    val poolHeater: String = "",
    val weatherEntity: String = "",
    val doorbellCamera: String = "",
    val doorbellTrigger: String = "",
    val doorbellSpeaker: String = "",
    val doorbellReplyScript: String = "",
    val doorbellLight: String = "",
    val doorbellQuickReplies: List<String> = emptyList(),
    val broadcastScript: String = "",
    val excludedEntities: List<String> = emptyList(),
    val savedScenes: List<WearSavedScene> = emptyList(),
    val sharedTimers: List<WearSharedTimer> = emptyList(),
    val familyLocator: WearSharedFamilyLocatorConfig = WearSharedFamilyLocatorConfig(),
    val userAccessPolicies: List<WearUserAccessPolicy> = emptyList(),
) {
    fun resolvedEvs(): List<WearSharedEvConfig> {
        if (evs.isNotEmpty()) return evs
        val legacy = WearSharedEvConfig(
            name = evName,
            prefix = evPrefix,
            batteryLevel = evBatteryLevel,
            range = evRange,
            charging = evCharging,
            power = evPower,
            cable = evCable,
            location = evLocation,
            lock = evLock,
            insideTemp = evInsideTemp,
            climate = evClimate,
        )
        return if (legacy.name.isNotBlank() || legacy.prefix.isNotBlank() || legacy.batteryLevel.isNotBlank() || legacy.range.isNotBlank()) {
            listOf(legacy)
        } else {
            emptyList()
        }
    }
}

@Serializable
data class WearSharedHomeConfig(
    val version: Int = 1,
    val updatedAt: Long = 0L,
    val homeName: String = "",
    val entities: WearSharedEntityConfig = WearSharedEntityConfig(),
)

object WearUrlPolicy {
    fun normalizeUrl(raw: String, defaultHttps: Boolean = false): String =
        com.houseconsole.core.ha.HaUrlPolicy.normalizeUrl(raw, defaultHttps)

    fun isLocalAddress(url: String): Boolean =
        com.houseconsole.core.ha.HaUrlPolicy.isLocalAddress(url)
}

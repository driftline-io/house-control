package com.houseconsole.core.ha

import kotlinx.serialization.Serializable

/**
 * Shared Wearable Data Layer contract & serialized DTOs shared verbatim between `:app` (phone)
 * and `:wear` (Wear OS) so schema fields never drift across APK builds.
 */
object CoreWearSyncContract {
    const val PATH_CREDENTIALS_MSG = "/house/credentials"
    const val PATH_CREDENTIALS_DATA = "/house/credentials_state"
    const val PATH_GLANCE_DATA = "/house/glance"
    const val PATH_REQUEST_SYNC = "/house/request_sync"
    const val PATH_DOORBELL_MSG = "/house/doorbell"
    const val KEY_PAYLOAD = "payload_json"
    const val KEY_TIMESTAMP = "ts"
    const val HA_CONFIG_STORAGE_URL_PATH = HouseControlProtocol.HA_CONFIG_STORAGE_URL_PATH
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
    val evRangeUnit: String = "km",
    val evState: String? = null,
    val peopleHomeCount: Int = 0,
    val isRestricted: Boolean = false,
    val pulseCode: Int = 0,
    val isFahrenheit: Boolean = false,
    val isImperialDistance: Boolean = false,
)

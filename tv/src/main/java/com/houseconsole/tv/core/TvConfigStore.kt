package com.houseconsole.tv.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class TvConnectionConfig(
    val homeName: String = "",
    val haLocalUrl: String = "",
    val haRemoteUrl: String = "",
    val pairedViaPhone: Boolean = false,
    val lastConnectedAtMs: Long = 0L,
) {
    val hasHaUrl: Boolean get() = haLocalUrl.isNotBlank() || haRemoteUrl.isNotBlank()
}

@Serializable
data class TvAmbientPrefs(
    val autoAmbientIdleSec: Int = 300,
    val defaultMode: String = "energy",
    val enabledModes: Set<String> = setOf("clock", "energy", "night_sky", "weather"),
    val autoNowPlaying: Boolean = true,
    val cameraRefreshSec: Int = 3,
    val enableHlsStreams: Boolean = true,
    val motionLevel: String = "full",
)

/**
 * Stores Google TV / Android TV connection settings, AES-GCM encrypted HA tokens, and TV preferences.
 */
class TvConfigStore(
    context: Context,
    internal val secrets: TvSecrets,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<TvConnectionConfig> = _config.asStateFlow()

    private val _ambientPrefs = MutableStateFlow(loadAmbientPrefs())
    val ambientPrefs: StateFlow<TvAmbientPrefs> = _ambientPrefs.asStateFlow()

    private val _signedIn = MutableStateFlow(hasCredentials() && _config.value.hasHaUrl)
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    val currentConfig: TvConnectionConfig get() = _config.value
    val currentAmbientPrefs: TvAmbientPrefs get() = _ambientPrefs.value

    fun hasCredentials(): Boolean = !secrets.get(KEY_LLAT).isNullOrBlank()
    fun llatToken(): String? = secrets.get(KEY_LLAT)?.takeIf { it.isNotBlank() }

    fun saveLogin(
        localUrl: String,
        remoteUrl: String = "",
        token: String,
        homeName: String = "",
        pairedViaPhone: Boolean = false,
    ): Boolean {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) return false
        val normLocal = TvUrlPolicy.normalizeUrl(localUrl, defaultHttps = false)
        val normRemote = TvUrlPolicy.normalizeUrl(remoteUrl, defaultHttps = true)
        val finalLocal: String
        val finalRemote: String
        if (normRemote.isBlank() && normLocal.isNotBlank() && !TvUrlPolicy.isLocalAddress(normLocal)) {
            finalLocal = ""
            finalRemote = TvUrlPolicy.normalizeUrl(normLocal, defaultHttps = true)
        } else {
            finalLocal = normLocal
            finalRemote = normRemote
        }
        if (finalLocal.isBlank() && finalRemote.isBlank()) return false

        secrets.put(KEY_LLAT, cleanToken)
        val next = TvConnectionConfig(
            homeName = homeName.trim(),
            haLocalUrl = finalLocal,
            haRemoteUrl = finalRemote,
            pairedViaPhone = pairedViaPhone,
            lastConnectedAtMs = System.currentTimeMillis(),
        )
        prefs.edit().putString(KEY_CONFIG_JSON, json.encodeToString(next)).apply()
        _config.value = next
        _signedIn.value = true
        return true
    }

    fun updateAmbientPrefs(next: TvAmbientPrefs) {
        prefs.edit().putString(KEY_AMBIENT_JSON, json.encodeToString(next)).apply()
        _ambientPrefs.value = next
    }

    fun clearCredentials() {
        secrets.clearAll()
        val wiped = TvConnectionConfig()
        prefs.edit().remove(KEY_CONFIG_JSON).apply()
        _config.value = wiped
        _signedIn.value = false
    }

    private fun loadConfig(): TvConnectionConfig {
        val raw = prefs.getString(KEY_CONFIG_JSON, null) ?: return TvConnectionConfig()
        return runCatching { json.decodeFromString<TvConnectionConfig>(raw) }.getOrDefault(TvConnectionConfig())
    }

    private fun loadAmbientPrefs(): TvAmbientPrefs {
        val raw = prefs.getString(KEY_AMBIENT_JSON, null) ?: return TvAmbientPrefs()
        return runCatching { json.decodeFromString<TvAmbientPrefs>(raw) }.getOrDefault(TvAmbientPrefs())
    }

    private companion object {
        const val PREFS = "tv_house_config"
        const val KEY_CONFIG_JSON = "config_json"
        const val KEY_AMBIENT_JSON = "ambient_json"
        const val KEY_LLAT = "ha_llat"
    }
}

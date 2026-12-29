package com.houseconsole.app.core

import android.content.Context
import com.houseconsole.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import androidx.core.content.edit

class AppConfigStore(context: Context, private val secrets: Secrets) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private val lock = Any()

    private val _config = MutableStateFlow(loadInitial(secrets))
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    val current: AppConfig get() = _config.value

    private fun loadInitial(secrets: Secrets): AppConfig {
        val raw = prefs.getString(KEY_JSON, null)
        if (!raw.isNullOrBlank()) {
            runCatching { json.decodeFromString<AppConfig>(raw) }.getOrNull()?.let { parsed ->
                val legacyWifiPass = parsed.entities.guestStay.wifiPassword.trim()
                val secretWifiPass = secrets.get(SECRET_GUEST_WIFI_PASS).orEmpty()
                val effectiveWifiPass = secretWifiPass.ifBlank { legacyWifiPass }
                if (legacyWifiPass.isNotEmpty()) {
                    if (secretWifiPass.isBlank()) secrets.put(SECRET_GUEST_WIFI_PASS, legacyWifiPass)
                    val sanitized = parsed.copy(entities = parsed.entities.copy(guestStay = parsed.entities.guestStay.copy(wifiPassword = "")))
                    persist(sanitized)
                }
                return parsed.copy(entities = parsed.entities.copy(guestStay = parsed.entities.guestStay.copy(wifiPassword = effectiveWifiPass)))
            }
        }
        // Seamless migration for local personal builds that supply BuildConfig defaults via gitignored local.properties
        val hasBuildDefaults = BuildConfig.DEFAULT_HA_LAN.isNotBlank() || BuildConfig.DEFAULT_HA_REMOTE.isNotBlank()
        if (hasBuildDefaults) {
            val hasExistingSession = secrets.get("ha-refresh") != null || secrets.get("ha-llat") != null
            val hasHouse = BuildConfig.DEFAULT_HOUSE_LAN.isNotBlank() || BuildConfig.DEFAULT_HOUSE_REMOTE.isNotBlank()
            val seeded = AppConfig(
                homeName = BuildConfig.DEFAULT_HOME_NAME,
                haLocalUrl = AppConfig.normalizeUrl(BuildConfig.DEFAULT_HA_LAN),
                haRemoteUrl = AppConfig.normalizeUrl(BuildConfig.DEFAULT_HA_REMOTE, defaultHttps = true),
                authMode = if (BuildConfig.DEFAULT_CLIENT_ID.isNotBlank()) AppConfig.AUTH_OAUTH else AppConfig.AUTH_TOKEN,
                oauthClientId = BuildConfig.DEFAULT_CLIENT_ID.trim(),
                enable3d = hasHouse,
                houseLocalUrl = AppConfig.normalizeUrl(BuildConfig.DEFAULT_HOUSE_LAN),
                houseRemoteUrl = AppConfig.normalizeUrl(BuildConfig.DEFAULT_HOUSE_REMOTE, defaultHttps = true),
                setupComplete = hasExistingSession,
            )
            if (hasExistingSession) persist(seeded)
            return seeded
        }
        return AppConfig()
    }

    fun save(updated: AppConfig) {
        synchronized(lock) {
            saveLocked(updated)
        }
    }

    private fun saveLocked(updated: AppConfig) {
        val wifiPass = updated.entities.guestStay.wifiPassword.trim()
        if (wifiPass.isNotEmpty()) secrets.put(SECRET_GUEST_WIFI_PASS, wifiPass) else secrets.delete(SECRET_GUEST_WIFI_PASS)
        val clean = updated.copy(
            homeName = updated.homeName.trim(),
            haLocalUrl = AppConfig.normalizeUrl(updated.haLocalUrl),
            haRemoteUrl = AppConfig.normalizeUrl(updated.haRemoteUrl, defaultHttps = true),
            oauthClientId = updated.oauthClientId.trim(),
            houseLocalUrl = AppConfig.normalizeUrl(updated.houseLocalUrl),
            houseRemoteUrl = AppConfig.normalizeUrl(updated.houseRemoteUrl, defaultHttps = true),
            otaUrl = AppConfig.normalizeUrl(updated.otaUrl, defaultHttps = true),
        )
        persist(clean.copy(entities = clean.entities.copy(guestStay = clean.entities.guestStay.copy(wifiPassword = ""))))
        _config.value = clean
        Endpoints.reset()
    }

    /** Wipes synced household entity mappings, secrets, and access policies when signing out. */
    fun clearHouseholdDataOnSignOut() {
        synchronized(lock) {
            secrets.delete(SECRET_GUEST_WIFI_PASS)
            val cur = _config.value
            val wiped = cur.copy(
                entities = EntityConfig(),
                lastSyncedConfigAt = 0L,
                musicAssistantEnabled = false,
                musicAssistantUrl = "",
                weatherEnsembleEnabled = false,
            )
            persist(wiped)
            _config.value = wiped
            Endpoints.reset()
        }
    }

    fun update(transform: (AppConfig) -> AppConfig) {
        synchronized(lock) {
            saveLocked(transform(_config.value))
        }
    }

    fun exportJson(): String = json.encodeToString(
        _config.value.copy(entities = _config.value.entities.sanitizedForSharedSync()),
    )

    fun importJson(raw: String): Result<AppConfig> = runCatching {
        synchronized(lock) {
            val parsed = json.decodeFromString<AppConfig>(raw)
            saveLocked(parsed.copy(setupComplete = _config.value.setupComplete || parsed.setupComplete))
            _config.value
        }
    }

    /**
     * Applies a household config pulled from Home Assistant (`house-console-config` storage).
     * Returns true if the local config was updated; false if it was already up to date.
     */
    fun applySharedConfig(shared: SharedHomeConfig, force: Boolean = false): Boolean = synchronized(lock) {
        val cur = _config.value
        val localEmpty = !cur.entities.hasAnyEntityMapping() && shared.entities.hasAnyEntityMapping()
        if (!force && !localEmpty) {
            // Use strict `<` so app upgrades that add newly recognized fields still hydrate
            // when `shared.updatedAt == cur.lastSyncedConfigAt` (unchanged configs short-circuit below).
            if (shared.updatedAt > 0L && shared.updatedAt < cur.lastSyncedConfigAt) return@synchronized false
            if (shared.updatedAt <= 0L && cur.lastSyncedConfigAt > 0L) return@synchronized false
        }
        val merged = cur.withSharedHomeConfig(shared)
        if (merged == cur) return@synchronized false
        saveLocked(merged)
        true
    }

    fun markConfigSynced(updatedAt: Long) {
        if (updatedAt > _config.value.lastSyncedConfigAt) {
            save(_config.value.copy(lastSyncedConfigAt = updatedAt))
        }
    }

    private fun persist(cfg: AppConfig) {
        prefs.edit { putString(KEY_JSON, json.encodeToString(cfg)) }
    }

    private companion object {
        const val PREFS = "app_config"
        const val KEY_JSON = "config_json"
        const val SECRET_GUEST_WIFI_PASS = "guest-stay-wifi-password"
    }
}

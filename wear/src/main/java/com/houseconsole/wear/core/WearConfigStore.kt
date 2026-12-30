package com.houseconsole.wear.core

import android.content.ComponentName
import android.content.Context
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.houseconsole.wear.surfaces.EnergyComplicationService
import com.houseconsole.wear.surfaces.EvComplicationService
import com.houseconsole.wear.surfaces.HomeStatusComplicationService
import com.houseconsole.wear.surfaces.HouseQuickTileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Stores watch connection settings, AES-GCM encrypted HA tokens, and cached glance snapshots,
 * and notifies Wear OS Tiles and Watch Face Complications whenever fresh state arrives.
 */
class WearConfigStore(
    private val context: Context,
    internal val secrets: WearSecrets,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<WearConnectionConfig> = _config.asStateFlow()

    private val _glance = MutableStateFlow(loadGlance())
    val glance: StateFlow<WearGlanceSnapshot> = _glance.asStateFlow()

    private val _signedIn = MutableStateFlow(hasCredentials())
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    val currentConfig: WearConnectionConfig get() = _config.value
    val currentGlance: WearGlanceSnapshot get() = _glance.value

    fun hasCredentials(): Boolean =
        !secrets.get(KEY_LLAT).isNullOrBlank() || !secrets.get(KEY_REFRESH).isNullOrBlank()

    fun llatToken(): String? = secrets.get(KEY_LLAT)?.takeIf { it.isNotBlank() }
    fun refreshToken(): String? = secrets.get(KEY_REFRESH)?.takeIf { it.isNotBlank() }
    fun cachedAccessToken(): String? = secrets.get(KEY_ACCESS)?.takeIf { it.isNotBlank() }

    fun saveCachedAccessToken(token: String?) {
        secrets.put(KEY_ACCESS, token?.takeIf { it.isNotBlank() })
    }

    /** Applies an encrypted credential payload synced from the paired Android phone. */
    fun applySyncedCredentials(payload: WearCredentialPayload): Boolean {
        if (payload.signedOut) {
            clearCredentials()
            return false
        }
        val incomingTs = payload.issuedAtMs
        val currentTs = _config.value.lastSyncedAtMs
        if (incomingTs > 0L && currentTs > 0L && incomingTs < currentTs) {
            return false
        }
        val local = WearUrlPolicy.normalizeUrl(payload.haLocalUrl, defaultHttps = false)
        val remote = WearUrlPolicy.normalizeUrl(payload.haRemoteUrl, defaultHttps = true)
        if (local.isBlank() && remote.isBlank()) return false
        val llat = payload.llatToken.trim()
        val refresh = payload.refreshToken.trim()
        if (llat.isBlank() && refresh.isBlank()) return false

        secrets.put(KEY_LLAT, llat.ifBlank { null })
        secrets.put(KEY_REFRESH, refresh.ifBlank { null })
        secrets.put(KEY_ACCESS, payload.accessToken.trim().ifBlank { null })

        val cfg = WearConnectionConfig(
            homeName = payload.homeName.trim(),
            haLocalUrl = local,
            haRemoteUrl = remote,
            authMode = if (llat.isNotBlank()) "token" else payload.authMode.ifBlank { "oauth" },
            oauthClientId = payload.oauthClientId.trim(),
            syncedFromPhone = true,
            lastSyncedAtMs = if (payload.issuedAtMs > 0L) payload.issuedAtMs else System.currentTimeMillis(),
        )
        persistConfig(cfg)
        _config.value = cfg
        _signedIn.value = true
        return true
    }

    /** Standalone watch fallback sign-in (URL + Long-Lived Access Token). */
    fun saveManualLogin(url: String, token: String, homeName: String = "") {
        val cleanUrl = WearUrlPolicy.normalizeUrl(url, defaultHttps = !WearUrlPolicy.isLocalAddress(url))
        val isLocal = WearUrlPolicy.isLocalAddress(cleanUrl)
        val cleanToken = token.trim()
        secrets.put(KEY_LLAT, cleanToken)
        secrets.put(KEY_REFRESH, null)
        secrets.put(KEY_ACCESS, null)
        val isSameServer = if (isLocal) {
            localMatches(_config.value.haLocalUrl, cleanUrl)
        } else {
            localMatches(_config.value.haRemoteUrl, cleanUrl)
        }
        val cfg = WearConnectionConfig(
            homeName = homeName.trim().ifBlank { if (isSameServer) _config.value.homeName else "" },
            haLocalUrl = if (isLocal) cleanUrl else if (isSameServer) _config.value.haLocalUrl else "",
            haRemoteUrl = if (!isLocal) cleanUrl else if (isSameServer) _config.value.haRemoteUrl else "",
            authMode = "token",
            oauthClientId = "",
            syncedFromPhone = false,
            lastSyncedAtMs = System.currentTimeMillis(),
        )
        persistConfig(cfg)
        _config.value = cfg
        _signedIn.value = true
    }

    fun clearCredentials() {
        secrets.clearAll()
        val wiped = WearConnectionConfig()
        persistConfig(wiped)
        _config.value = wiped
        _signedIn.value = false
        saveGlance(WearGlanceSnapshot())
    }

    fun saveGlance(snapshot: WearGlanceSnapshot) {
        _glance.value = snapshot
        prefs.edit().putString(KEY_GLANCE_JSON, json.encodeToString(snapshot)).apply()
        requestSurfacesUpdate()
    }

    fun requestSurfacesUpdate() {
        runCatching {
            TileService.getUpdater(context).requestUpdate(HouseQuickTileService::class.java)
        }
        listOf(
            EnergyComplicationService::class.java,
            EvComplicationService::class.java,
            HomeStatusComplicationService::class.java,
        ).forEach { cls ->
            runCatching {
                ComplicationDataSourceUpdateRequester
                    .create(context, ComponentName(context, cls))
                    .requestUpdateAll()
            }
        }
    }

    private fun persistConfig(cfg: WearConnectionConfig) {
        prefs.edit().putString(KEY_CONFIG_JSON, json.encodeToString(cfg)).apply()
    }

    private fun loadConfig(): WearConnectionConfig {
        val raw = prefs.getString(KEY_CONFIG_JSON, null) ?: return WearConnectionConfig()
        return runCatching { json.decodeFromString<WearConnectionConfig>(raw) }.getOrDefault(WearConnectionConfig())
    }

    private fun loadGlance(): WearGlanceSnapshot {
        val raw = prefs.getString(KEY_GLANCE_JSON, null) ?: return WearGlanceSnapshot()
        return runCatching { json.decodeFromString<WearGlanceSnapshot>(raw) }.getOrDefault(WearGlanceSnapshot())
    }

    private fun localMatches(existing: String, candidate: String): Boolean =
        existing.isNotBlank() && existing.trimEnd('/').equals(candidate.trimEnd('/'), ignoreCase = true)

    companion object {
        private const val PREFS = "wear_house_config"
        private const val KEY_CONFIG_JSON = "config_json"
        private const val KEY_GLANCE_JSON = "glance_json"
        private const val KEY_LLAT = "ha_llat"
        private const val KEY_REFRESH = "ha_refresh"
        private const val KEY_ACCESS = "ha_access"
    }
}

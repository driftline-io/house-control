package com.houseconsole.app.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Resolves the active Home Assistant and OTA endpoints from [AppConfigStore].
 * Probes LAN once per network change, defending against captive-portal or foreign-Wi-Fi LAN spoofing.
 */
object Endpoints {
    @Volatile private var store: AppConfigStore? = null
    @Volatile private var testConfigOverride: AppConfig? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var home: Boolean? = null

    internal fun setTestConfig(cfg: AppConfig?) {
        testConfigOverride = cfg
        home = null
    }

    fun init(configStore: AppConfigStore) {
        store = configStore
        home = null
    }

    fun init(context: Context, configStore: AppConfigStore) {
        appContext = context.applicationContext
        store = configStore
        home = null
    }

    fun reset() { home = null }

    fun currentConfig(): AppConfig = testConfigOverride ?: store?.current ?: AppConfig()

    /** Strict origin equality check (`scheme`, `host`, `port`) rejecting embedded `user:pass@` authority spoofing. */
    fun isSameOrigin(url: String, baseUrl: String): Boolean =
        com.houseconsole.core.ha.HaUrlPolicy.isSameOrigin(url, baseUrl)

    /** True only when [url] is HTTPS and strictly matches a configured trusted remote origin. */
    fun isTrustedCompanionOrigin(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        val cfg = currentConfig()
        return (cfg.haRemoteUrl.isNotBlank() && isSameOrigin(url, cfg.haRemoteUrl)) ||
            (cfg.houseRemoteUrl.isNotBlank() && isSameOrigin(url, cfg.houseRemoteUrl))
    }

    /** True when [url] targets a private RFC1918 / ULA / loopback / `.local` LAN address (excludes CGNAT 100.64/10). */
    fun isLocalAddress(url: String): Boolean =
        com.houseconsole.core.ha.HaUrlPolicy.isLocalAddress(url)

    /** Returns the active Wi-Fi SSID if readable by the OS (null when unavailable or unknown). */
    @Suppress("DEPRECATION")
    fun currentWifiSsid(context: Context? = appContext): String? {
        val ctx = context ?: return null
        return runCatching {
            val wm = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: return null
            val raw = wm.connectionInfo?.ssid?.trim()?.removePrefix("\"")?.removeSuffix("\"")
            raw?.takeIf { it.isNotBlank() && !it.equals("<unknown ssid>", ignoreCase = true) }
        }.getOrNull()
    }

    const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

    /** True on Android < 17 or when `ACCESS_LOCAL_NETWORK` has been explicitly granted by the user. */
    fun hasLocalNetworkPermission(context: Context? = appContext): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 37) return true
        val ctx = context ?: return false
        return androidx.core.content.ContextCompat.checkSelfPermission(
            ctx,
            PERMISSION_ACCESS_LOCAL_NETWORK,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    internal fun isOnLocalNetworkTransport(context: Context? = appContext): Boolean {
        val ctx = context ?: return true
        return runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }.getOrDefault(true)
    }

    /** Validates that a `/manifest.json` body actually belongs to Home Assistant (not a captive-portal HTML 200). */
    internal fun isValidHaManifest(contentType: String?, body: String): Boolean =
        com.houseconsole.core.ha.HaUrlPolicy.isValidHaManifest(contentType, body)

    suspend fun atHome(http: OkHttpClient): Boolean {
        val cfg = currentConfig()
        val lan = cfg.haLocalUrl
        val remote = cfg.haRemoteUrl
        if (lan.isBlank()) return false
        if (remote.isBlank()) return true
        home?.let { return it }

        // Never probe cleartext LAN over cellular, VPN-only transports, or without API 37 local network permission
        if (!isOnLocalNetworkTransport() || !hasLocalNetworkPermission()) {
            home = false
            return false
        }

        // If the household pinned a Home Wi-Fi SSID and we are on a different or unknown Wi-Fi network, refuse cleartext LAN
        val pinnedSsid = cfg.homeWifiSsid.trim()
        if (pinnedSsid.isNotBlank() && lan.startsWith("http://", ignoreCase = true)) {
            val activeSsid = currentWifiSsid()
            if (activeSsid == null || !activeSsid.equals(pinnedSsid, ignoreCase = true)) {
                home = false
                return false
            }
        }

        val quick = http.newBuilder()
            .connectTimeout(800, TimeUnit.MILLISECONDS)
            .readTimeout(1500, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        val ok = withContext(Dispatchers.IO) {
            com.houseconsole.core.ha.suspendRunCatching {
                quick.newCall(Request.Builder().url("$lan/manifest.json").build()).execute().use { res ->
                    res.code == 200 && isValidHaManifest(res.header("Content-Type"), res.body.string())
                }
            }.getOrDefault(false)
        }
        home = ok
        return ok
    }

    /** Active Home Assistant base URL (LAN when verified on home network, else HTTPS remote). */
    suspend fun ha(http: OkHttpClient): String {
        val cfg = currentConfig()
        if (cfg.haLocalUrl.isBlank()) return cfg.haRemoteUrl
        if (cfg.haRemoteUrl.isBlank()) return cfg.haLocalUrl
        return if (atHome(http)) cfg.haLocalUrl else cfg.haRemoteUrl
    }

    /** Active optional companion server base URL, or null if disabled / unconfigured. */
    suspend fun house(http: OkHttpClient): String? {
        val cfg = currentConfig()
        if (!cfg.hasHouseServer) return null
        if (cfg.houseLocalUrl.isBlank()) return cfg.houseRemoteUrl
        if (cfg.houseRemoteUrl.isBlank()) return cfg.houseLocalUrl
        return if (atHome(http)) cfg.houseLocalUrl else cfg.houseRemoteUrl
    }

    fun houseRemoteOrLocal(): String? {
        val cfg = currentConfig()
        if (!cfg.hasHouseServer) return null
        return cfg.houseRemoteUrl.ifBlank { cfg.houseLocalUrl }.ifBlank { null }
    }

    /** Optional OTA update base URL (prefers explicit otaUrl, then houseRemoteUrl). */
    fun otaBase(): String? = currentConfig().effectiveOtaUrl.ifBlank { null }

    fun ws(haBase: String) = "${haBase.replaceFirst("http", "ws")}/api/websocket"
}

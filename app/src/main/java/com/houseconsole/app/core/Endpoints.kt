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
    fun isSameOrigin(url: String, baseUrl: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        val b = baseUrl.toHttpUrlOrNull() ?: return false
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) return false
        if (b.username.isNotEmpty() || b.password.isNotEmpty()) return false
        return u.scheme.equals(b.scheme, ignoreCase = true) &&
            u.host.equals(b.host, ignoreCase = true) &&
            u.port == b.port
    }

    /** True only when [url] is HTTPS and strictly matches a configured trusted remote origin. */
    fun isTrustedCompanionOrigin(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        val cfg = currentConfig()
        return (cfg.haRemoteUrl.isNotBlank() && isSameOrigin(url, cfg.haRemoteUrl)) ||
            (cfg.houseRemoteUrl.isNotBlank() && isSameOrigin(url, cfg.houseRemoteUrl))
    }

    /** True when [url] targets a private RFC1918 / CGNAT / ULA / loopback / `.local` LAN address. */
    fun isLocalAddress(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.lowercase()?.trim('[', ']') ?: return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" ||
            host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home") || host.endsWith(".internal") ||
            (!host.contains('.') && !host.contains(':'))
        ) {
            return true
        }
        if (isLocalIpv6Host(host)) return true
        val parts = host.split('.')
        if (parts.size == 4) {
            val a = parts[0].toIntOrNull() ?: return false
            val b = parts[1].toIntOrNull() ?: return false
            if (a == 10 || a == 127) return true
            if (a == 192 && b == 168) return true
            if (a == 172 && b in 16..31) return true
            if (a == 100 && b in 64..127) return true // Tailscale / CGNAT
        }
        return false
    }

    private fun isLocalIpv6Host(raw: String): Boolean {
        val clean = raw.substringBefore('%').lowercase()
        if (':' !in clean) return false
        if (!clean.all { it in "0123456789abcdef:" }) return false
        val firstHextet = clean.substringBefore(':')
        if (firstHextet.isEmpty() || firstHextet.length > 4) return false
        val value = firstHextet.toIntOrNull(16) ?: return false
        return (value in 0xFC00..0xFDFF) || ((value and 0xFFC0) == 0xFE80)
    }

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

    private fun isOnLocalNetworkTransport(): Boolean {
        val ctx = appContext ?: return true
        return runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }.getOrDefault(true)
    }

    /** Validates that a `/manifest.json` body actually belongs to Home Assistant (not a captive-portal HTML 200). */
    internal fun isValidHaManifest(contentType: String?, body: String): Boolean {
        if (body.isBlank() || body.length > 64_000) return false
        if (contentType != null && !contentType.contains("json", ignoreCase = true) && !contentType.contains("manifest", ignoreCase = true)) {
            return false
        }
        val obj = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return false
        val name = (obj["name"] as? JsonPrimitive)?.content.orEmpty()
        val shortName = (obj["short_name"] as? JsonPrimitive)?.content.orEmpty()
        val startUrl = (obj["start_url"] as? JsonPrimitive)?.content.orEmpty()
        val isHa = name.contains("Home Assistant", ignoreCase = true) || shortName.equals("Assistant", ignoreCase = true)
        return isHa && startUrl.isNotBlank()
    }

    suspend fun atHome(http: OkHttpClient): Boolean {
        val cfg = currentConfig()
        val lan = cfg.haLocalUrl
        val remote = cfg.haRemoteUrl
        if (lan.isBlank()) return false
        if (remote.isBlank()) return true
        home?.let { return it }

        // Never probe cleartext LAN over cellular or VPN-only transports
        if (!isOnLocalNetworkTransport()) {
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
            runCatching {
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

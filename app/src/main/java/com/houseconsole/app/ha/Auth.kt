package com.houseconsole.app.ha

import android.content.Context
import android.net.Uri
import com.houseconsole.app.BuildConfig
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.AppConfigStore
import com.houseconsole.app.core.Secrets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.SecureRandom
import androidx.core.net.toUri

/**
 * Authenticates with Home Assistant via either:
 * 1. Long-Lived Access Token (recommended for self-hosted / LAN / friends — zero external hosting required), or
 * 2. Home Assistant OAuth2 IndieAuth (optional, for users with a remote HTTPS HA + hosted client_id URL).
 * Tokens are stored AES-GCM encrypted in AndroidKeyStore via [Secrets].
 */
class Auth(
    context: Context,
    private val http: OkHttpClient,
    private val secrets: Secrets,
    private val configStore: AppConfigStore,
) {
    private val redirect = "${if (BuildConfig.DEBUG) "${BuildConfig.AUTH_SCHEME}-debug" else BuildConfig.AUTH_SCHEME}://auth"
    private val _signedIn = MutableStateFlow(secrets.get(LLAT) != null || secrets.get(REFRESH) != null)
    val signedIn: StateFlow<Boolean> = _signedIn
    val error = MutableStateFlow<String?>(null)
    private val noRedirectHttp: OkHttpClient by lazy {
        http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    }
    private val lock = Mutex()
    private val okHttpScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    @Volatile private var access: String? = null
    @Volatile private var expiresAt = 0L
    @Volatile private var pendingState: String? = null
    @Volatile private var pendingStateIssuedAtMs = 0L

    /** Non-`runBlocking`, timeout-bounded access token lookup for OkHttp background worker threads. */
    fun blockingTokenForOkHttp(timeoutMs: Long = 8_000L): String {
        cachedAccessToken()?.let { return it }
        val fut = java.util.concurrent.CompletableFuture<String>()
        okHttpScope.launch {
            fut.complete(runCatching { token() }.getOrDefault(""))
        }
        return runCatching { fut.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault("")
    }

    class SignedOut : Exception("Signed out of Home Assistant")

    /** Verifies a Home Assistant URL + Long-Lived Access Token against /api/config (or /api/). Returns HA location_name if available. */
    suspend fun testConnection(baseUrl: String, token: String): Result<String> = withContext(Dispatchers.IO) {
        val base = AppConfig.normalizeUrl(baseUrl)
        val cleanToken = token.trim()
        if (base.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter a Home Assistant URL."))
        if (cleanToken.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter a Long-Lived Access Token."))
        runCatching {
            val req = Request.Builder()
                .url("$base/api/config")
                .header("Authorization", "Bearer $cleanToken")
                .build()
            noRedirectHttp.newCall(req).execute().use { res ->
                if (res.code == 401) error("Token was rejected (HTTP 401). Check your Long-Lived Access Token.")
                if (!res.isSuccessful) error("Home Assistant returned HTTP ${res.code}.")
                val text = res.body.string()
                val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
                obj?.get("location_name")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "Home Assistant"
            }
        }
    }

    /** Saves a verified Long-Lived Access Token and marks the user signed in. */
    fun saveLongLivedToken(token: String) {
        val clean = token.trim()
        secrets.put(LLAT, clean)
        secrets.put(REFRESH, null)
        access = null
        expiresAt = 0
        error.value = null
        _signedIn.value = true
    }

    fun hasLongLivedToken(): Boolean = secrets.get(LLAT) != null

    /** Non-blocking snapshot of cached OAuth access token or LLAT for Media3 interceptor use. */
    fun cachedAccessToken(): String? =
        access?.takeIf { System.currentTimeMillis() < expiresAt - 30_000 } ?: secrets.get(LLAT)

    /** Stores an encrypted Long-Lived Access Token for a saved HomeProfile (never serialized in AppConfig JSON). */
    fun saveHomeToken(homeId: String, token: String) {
        val clean = token.trim()
        if (clean.isNotEmpty()) {
            secrets.put("$HOME_TOKEN_PREFIX$homeId", clean)
            secrets.delete("$HOME_REFRESH_PREFIX$homeId")
        }
    }

    fun homeToken(homeId: String): String? = secrets.get("$HOME_TOKEN_PREFIX$homeId")?.takeIf { it.isNotBlank() }
    private fun homeRefreshToken(homeId: String): String? = secrets.get("$HOME_REFRESH_PREFIX$homeId")?.takeIf { it.isNotBlank() }

    fun deleteHomeToken(homeId: String) {
        secrets.delete("$HOME_TOKEN_PREFIX$homeId")
        secrets.delete("$HOME_REFRESH_PREFIX$homeId")
    }

    /** Backs up active LLAT or OAuth refresh token under [previousHomeId] and restores [targetHomeId]'s credentials. */
    fun activateHomeProfileToken(previousHomeId: String?, targetHomeId: String): Boolean {
        if (!previousHomeId.isNullOrBlank()) {
            val curLlat = secrets.get(LLAT)?.takeIf { it.isNotBlank() }
            val curRefresh = secrets.get(REFRESH)?.takeIf { it.isNotBlank() }
            if (curLlat != null && homeToken(previousHomeId) == null) {
                secrets.put("$HOME_TOKEN_PREFIX$previousHomeId", curLlat)
            } else if (curRefresh != null && homeRefreshToken(previousHomeId) == null) {
                secrets.put("$HOME_REFRESH_PREFIX$previousHomeId", curRefresh)
            }
        }
        val nextTok = homeToken(targetHomeId)
        if (nextTok != null) {
            saveLongLivedToken(nextTok)
            return true
        }
        val nextRefresh = homeRefreshToken(targetHomeId)
        if (nextRefresh != null) {
            secrets.put(REFRESH, nextRefresh)
            secrets.put(LLAT, null)
            access = null
            expiresAt = 0
            error.value = null
            _signedIn.value = true
            return true
        }
        return false
    }

    /**
     * Camera-free passive snapshot poll for a saved Care-Home profile (`GET /api/states`).
     * Uses `noRedirectHttp` so Bearer tokens are never leaked across redirects, and enforces
     * HTTPS for any non-local remote URL.
     */
    suspend fun fetchCareHomeStates(profile: com.houseconsole.app.core.HomeProfile): Result<List<Entity>> = withContext(Dispatchers.IO) {
        val tok = homeToken(profile.id) ?: return@withContext Result.failure(IllegalStateException("No token stored for ${profile.name}"))
        val urls = listOf(profile.haLocalUrl, profile.haRemoteUrl)
            .map { AppConfig.normalizeUrl(it) }
            .filter { it.isNotBlank() }
            .distinct()
        if (urls.isEmpty()) return@withContext Result.failure(IllegalStateException("No URL configured for ${profile.name}"))
        var lastErr: Throwable? = null
        for (base in urls) {
            if (!com.houseconsole.app.core.Endpoints.isLocalAddress(base) && !base.startsWith("https://", ignoreCase = true)) {
                lastErr = IllegalStateException("Remote care-home URL requires HTTPS")
                continue
            }
            val res = runCatching {
                val req = Request.Builder()
                    .url("$base/api/states")
                    .header("Authorization", "Bearer $tok")
                    .build()
                noRedirectHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val text = resp.body.string()
                    val arr = Json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonArray ?: error("Invalid states payload")
                    arr.mapNotNull { el ->
                        val o = el as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                        val id = (o["entity_id"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@mapNotNull null
                        val st = (o["state"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "unknown"
                        val attrs = (o["attributes"] as? kotlinx.serialization.json.JsonObject) ?: kotlinx.serialization.json.JsonObject(emptyMap())
                        val lcIso = (o["last_changed"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                        val lcSec = lcIso?.let {
                            runCatching { java.time.Instant.parse(it).epochSecond.toDouble() }.getOrNull()
                        } ?: 0.0
                        Entity(id, st, attrs, lcSec)
                    }
                }
            }
            if (res.isSuccess) return@withContext res
            lastErr = res.exceptionOrNull()
        }
        Result.failure(lastErr ?: IllegalStateException("Unable to reach ${profile.name}"))
    }

    /** Snapshot of the active HA credentials for encrypted local phone-to-watch sync (Wearable Data Layer). */
    data class WatchAuthExport(
        val isLlat: Boolean,
        val llatToken: String? = null,
        val refreshToken: String? = null,
        val accessToken: String? = null,
    )

    internal fun exportForWatchSync(): WatchAuthExport? {
        val llat = secrets.get(LLAT)?.takeIf { it.isNotBlank() }
        if (llat != null) return WatchAuthExport(isLlat = true, llatToken = llat)
        val refresh = secrets.get(REFRESH)?.takeIf { it.isNotBlank() } ?: return null
        val curAccess = access?.takeIf { System.currentTimeMillis() < expiresAt - 60_000 }
        return WatchAuthExport(isLlat = false, refreshToken = refresh, accessToken = curAccess)
    }

    /** Restores credentials received from a trusted paired device over encrypted LAN transfer. */
    fun importPairedCredentials(llatToken: String?, refreshToken: String?) {
        val cleanLlat = llatToken?.trim().orEmpty()
        val cleanRefresh = refreshToken?.trim().orEmpty()
        if (cleanLlat.isNotEmpty()) {
            saveLongLivedToken(cleanLlat)
        } else if (cleanRefresh.isNotEmpty()) {
            secrets.put(REFRESH, cleanRefresh)
            secrets.put(LLAT, null)
            access = null
            expiresAt = 0
            error.value = null
            _signedIn.value = true
        }
    }

    /** The address of HA's login page, for a browser tab (OAuth mode). */
    suspend fun loginUri(): Uri {
        val cfg = configStore.current
        val base = cfg.haAuthBase
        require(base.isNotBlank()) { "Home Assistant URL is not configured." }
        if (!com.houseconsole.app.core.Endpoints.isLocalAddress(base)) {
            require(base.startsWith("https://", ignoreCase = true)) { "Remote OAuth sign-in requires HTTPS." }
        }
        val clientId = cfg.oauthClientId.ifBlank { error("OAuth Client ID URL is required for OAuth sign-in.") }
        val state = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        pendingState = state
        pendingStateIssuedAtMs = System.currentTimeMillis()
        return "$base/auth/authorize".toUri().buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirect)
            .appendQueryParameter("state", state)
            .build()
    }

    /** HA has sent the person back (scheme://auth?code=…&state=…): swap the code for tokens. */
    suspend fun finish(uri: Uri) {
        val code = uri.getQueryParameter("code")
        val expected = pendingState
        val issuedAt = pendingStateIssuedAtMs
        pendingState = null
        pendingStateIssuedAtMs = 0L
        val expired = issuedAt <= 0L || (System.currentTimeMillis() - issuedAt) > PENDING_STATE_TTL_MS
        if (code == null || expected == null || expired || uri.getQueryParameter("state") != expected) {
            error.value = if (expired && expected != null) "Sign-in timed out. Please try again." else "Sign-in was not finished."
            return
        }
        val cfg = configStore.current
        val base = cfg.haAuthBase
        val clientId = cfg.oauthClientId
        runCatching {
            grant(
                base,
                FormBody.Builder()
                    .add("grant_type", "authorization_code")
                    .add("code", code)
                    .add("client_id", clientId)
                    .build(),
                keepRefresh = true,
            )
            secrets.put(LLAT, null)
        }.onSuccess {
            error.value = null
            _signedIn.value = true
        }.onFailure {
            error.value = "Home Assistant did not accept the sign-in (${it.message})."
        }
    }

    /** Returns a valid access token (LLAT directly, or renewed OAuth access token). */
    suspend fun token(): String = lock.withLock {
        secrets.get(LLAT)?.let { return it }
        access?.let { if (System.currentTimeMillis() < expiresAt - 60_000) return it }
        val refresh = secrets.get(REFRESH) ?: throw SignedOut()
        val cfg = configStore.current
        val base = cfg.haAuthBase.ifBlank { throw SignedOut() }
        grant(
            base,
            FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refresh)
                .add("client_id", cfg.oauthClientId)
                .build(),
            keepRefresh = false,
        )
    }

    /** The access token was refused (e.g. HA restarted with tokens cleared): asked for afresh next time. */
    fun invalidate() {
        access = null
        expiresAt = 0
    }

    suspend fun signOut() {
        val refresh = secrets.get(REFRESH)
        val base = configStore.current.haAuthBase
        if (refresh != null && base.isNotBlank()) runCatching {
            withContext(Dispatchers.IO) {
                noRedirectHttp.newCall(
                    Request.Builder()
                        .url("$base/auth/revoke")
                        .post(FormBody.Builder().add("token", refresh).build())
                        .build()
                ).execute().close()
            }
        }
        forget()
    }

    private fun forget() {
        secrets.put(REFRESH, null)
        secrets.put(LLAT, null)
        access = null
        expiresAt = 0
        pendingState = null
        pendingStateIssuedAtMs = 0L
        _signedIn.value = false
    }

    private suspend fun grant(base: String, body: FormBody, keepRefresh: Boolean): String = withContext(Dispatchers.IO) {
        noRedirectHttp.newCall(Request.Builder().url("$base/auth/token").post(body).build()).execute().use { res ->
            val text = res.body.string()
            if (res.code == 400 && !keepRefresh) {
                forget()
                throw SignedOut()
            }
            if (!res.isSuccessful) throw IllegalStateException("HTTP ${res.code}")
            val o = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
                ?: error("Invalid token response")
            val tok = (o["access_token"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                ?: error("Missing access_token in response")
            access = tok
            expiresAt = System.currentTimeMillis() + (o["expires_in"]?.jsonPrimitive?.long ?: 1800) * 1000
            if (keepRefresh) {
                val rt = (o["refresh_token"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                    ?: error("Missing refresh_token in response")
                secrets.put(REFRESH, rt)
            }
            tok
        }
    }

    private companion object {
        const val REFRESH = "ha-refresh"
        const val LLAT = "ha-llat"
        const val HOME_TOKEN_PREFIX = "home-token-"
        const val HOME_REFRESH_PREFIX = "home-refresh-"
        const val PENDING_STATE_TTL_MS = 5 * 60_000L
    }
}

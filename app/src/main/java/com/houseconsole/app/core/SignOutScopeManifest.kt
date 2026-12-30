package com.houseconsole.app.core

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import java.io.File
import java.security.MessageDigest
import androidx.core.content.edit

/**
 * Clean-room Sign-Out Scope Manifest & Sweeper.
 * Enumerates every SharedPreferences file, internal cache directory, and JSON cache file so
 * sign-out or account switches cannot leak stale household/guest state on shared wall tablets.
 */
object SignOutScopeManifest {
    enum class Scope {
        /** Wiped on sign-out and on account/home switch. */
        SESSION_OR_HOUSEHOLD,
        /** Retained across sign-out (device-only display/kiosk preferences). */
        DEVICE_UI,
    }

    data class PrefsEntry(val name: String, val scope: Scope, val retainKeys: Set<String> = emptySet())

    val PREFS_TABLE: List<PrefsEntry> = listOf(
        PrefsEntry("alert_call_prefs", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("app", Scope.DEVICE_UI, retainKeys = setOf("dark", "wall", "ambient")),
        PrefsEntry("app_config", Scope.DEVICE_UI, retainKeys = setOf("config_json")),
        PrefsEntry("assistant", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("bedroom_sleep_coach", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("comfort_profiles_prefs", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("doorbell_lock_screen", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("doorbell_unifiedpush", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("energy_arbiter_prefs", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("energy_savings_prefs", Scope.SESSION_OR_HOUSEHOLD), // legacy cleanup
        PrefsEntry("energy_savings_ticker", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("entity_recency", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("family_chat_reads", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("family_geofence", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("family_tracker", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("floorplan_custom_pins", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("gemma_ai_prefs", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("ghost_automations", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("guest_mode", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("handover_packet", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("heliotwin_prefs", Scope.SESSION_OR_HOUSEHOLD), // legacy cleanup
        PrefsEntry("home_dossier", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("intercom_broadcast_prefs", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("intercom_history", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("kiosk_prefs", Scope.DEVICE_UI),
        PrefsEntry("lights_view_prefs", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("living_hearth", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("local_mcp", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("mould_dismissed", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("overview_layout", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("predictive_actions", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("secrets", Scope.SESSION_OR_HOUSEHOLD),
        PrefsEntry("solar_soiling", Scope.SESSION_OR_HOUSEHOLD), // legacy cleanup
    )

    val FILES_DIRS_TO_DELETE: List<String> = listOf(
        "snapshots",
        "model",
        "visitor_snapshots",
        "doorbell_snapshots",
        "floorplans",
        "telemetry",
    )

    val FILES_TO_DELETE: List<String> = listOf(
        "plan.json",
        "assistant_memory.json",
        "assistant_habits.json",
        "assistant_log.json",
        "vacation_light_history.json",
        "rooms_fingerprint.json",
        "overview-3d.jpg",
        "home_tz.txt",
        "home_units.json",
        "family-gps-buffer.json",
        "floorplan-proposal.json",
        "ha-cache.json",
        "ha-cache.json.tmp",
    )

    fun prefsToWipe(): List<String> =
        PREFS_TABLE.filter { it.scope == Scope.SESSION_OR_HOUSEHOLD }.map { it.name }

    fun prefsWithRetainedKeys(): List<PrefsEntry> =
        PREFS_TABLE.filter { it.scope == Scope.DEVICE_UI && it.retainKeys.isNotEmpty() }

    val MULTI_HOME_PRESERVED_SECRET_PREFIXES: List<String> = listOf(
        "home-token-",
        "home-refresh-",
        "lan_intercom_psk_",
        "push_e2e_",
    )

    val MULTI_HOME_PRESERVED_SECRET_KEYS: Set<String> = setOf(
        "ha-llat",
        "ha-refresh",
        "tls_cert_pins",
        "lan_intercom_psk",
        "push_e2e_key",
        "push_e2e_prev_key",
        "push_e2e_prev_expires_ms",
    )

    fun allDeclaredPrefsNames(): Set<String> = PREFS_TABLE.map { it.name }.toSet()
}

/**
 * Computes a deterministic identity fingerprint for `(haUrl, userId)` so switching homes or
 * accounts on a shared wall tablet triggers an automatic stale-state sweep.
 */
object AccountSwitchGuard {
    /**
     * Produces a LAN↔WAN-stable home key so dynamic endpoint switching for the same home
     * never triggers a false-positive SignOutSweeper wipe.
     */
    fun stableHomeKey(homeId: String, haLocalUrl: String, haRemoteUrl: String): String {
        val cleanId = homeId.trim().lowercase()
        if (cleanId.isNotEmpty()) return "id:$cleanId"
        val loc = AppConfig.normalizeUrl(haLocalUrl).lowercase()
        val rem = AppConfig.normalizeUrl(haRemoteUrl, defaultHttps = true).lowercase()
        return "urls:$loc|$rem"
    }

    fun fingerprint(haUrl: String, userId: String): String {
        val normalized = "${haUrl.trim().trimEnd('/').lowercase()}|${userId.trim().lowercase()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    /** Returns true when switching from a non-blank previous fingerprint to a different home/user. */
    fun didSwitch(previousFingerprint: String?, currentHaUrl: String, currentUserId: String): Boolean {
        val prev = previousFingerprint?.trim().orEmpty()
        if (prev.isEmpty()) return false
        return prev != fingerprint(currentHaUrl, currentUserId)
    }
}

object SignOutSweeper {
    private const val GUARD_PREFS = "account_guard"
    private const val KEY_ACTIVE_FP = "active_fingerprint"

    /** Wipes household caches while preserving multi-home keyring entries for saved home switching. */
    fun sweepForHomeSwitch(context: Context, filesDir: File = context.filesDir, wipeWebStorage: Boolean = true): Int {
        var clearedCount = 0
        SignOutScopeManifest.prefsToWipe().forEach { name ->
            runCatching {
                val sp = context.getSharedPreferences(name, Context.MODE_PRIVATE)
                if (name == "secrets") {
                    val toRemove = sp.all.keys.filter { key ->
                        key !in SignOutScopeManifest.MULTI_HOME_PRESERVED_SECRET_KEYS &&
                            SignOutScopeManifest.MULTI_HOME_PRESERVED_SECRET_PREFIXES.none { key.startsWith(it) }
                    }
                    sp.edit { toRemove.forEach { remove(it) } }
                } else {
                    sp.edit { clear() }
                }
                clearedCount++
            }
        }
        return clearSharedCachesAndRetainedPrefs(context, filesDir, wipeWebStorage, clearedCount)
    }

    private fun clearSharedCachesAndRetainedPrefs(
        context: Context,
        filesDir: File,
        wipeWebStorage: Boolean,
        initialCount: Int,
    ): Int {
        var clearedCount = initialCount
        SignOutScopeManifest.prefsWithRetainedKeys().forEach { entry ->
            runCatching {
                val sp = context.getSharedPreferences(entry.name, Context.MODE_PRIVATE)
                val toRemove = sp.all.keys.filter { it !in entry.retainKeys }
                sp.edit { toRemove.forEach { remove(it) } }
                clearedCount++
            }
        }
        runCatching {
            context.getSharedPreferences(GUARD_PREFS, Context.MODE_PRIVATE).edit { clear() }
        }
        SignOutScopeManifest.FILES_DIRS_TO_DELETE.forEach { dirName ->
            runCatching {
                val f = File(filesDir, dirName)
                if (f.exists()) f.deleteRecursively()
            }
        }
        SignOutScopeManifest.FILES_TO_DELETE.forEach { fileName ->
            runCatching {
                val f = File(filesDir, fileName)
                if (f.exists()) f.delete()
            }
        }
        runCatching { com.houseconsole.app.ui.CameraWallPreviewCache.clear() }
        if (wipeWebStorage) {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                WebStorage.getInstance().deleteAllData()
            }
        }
        runCatching { com.houseconsole.app.ui.CameraStreamPool.releaseAll() }
        runCatching { NvrClipRepository.clearCaches() }
        return clearedCount
    }

    /** Wipes every manifest-declared session/household prefs file, cache file, and WebView store. */
    fun sweep(context: Context, filesDir: File = context.filesDir, wipeWebStorage: Boolean = true): Int {
        var clearedCount = 0
        SignOutScopeManifest.prefsToWipe().forEach { name ->
            runCatching {
                val sp = context.getSharedPreferences(name, Context.MODE_PRIVATE)
                sp.edit { clear() }
                clearedCount++
            }
        }
        return clearSharedCachesAndRetainedPrefs(context, filesDir, wipeWebStorage, clearedCount)
    }

    /** Records the active `(haUrl, userId)` fingerprint and sweeps stale data if the account changed. */
    fun checkAndSweepOnSwitch(
        context: Context,
        haUrl: String,
        userId: String,
        legacyCandidateUrls: List<String> = emptyList(),
    ): Boolean {
        val guard = context.getSharedPreferences(GUARD_PREFS, Context.MODE_PRIVATE)
        val prev = guard.getString(KEY_ACTIVE_FP, null)?.trim().orEmpty()
        val nextFp = AccountSwitchGuard.fingerprint(haUrl, userId)
        if (prev.isNotEmpty() && prev != nextFp) {
            val matchesLegacy = legacyCandidateUrls.any { cand ->
                val trimmed = cand.trim()
                trimmed.isNotEmpty() && prev == AccountSwitchGuard.fingerprint(trimmed, userId)
            }
            if (matchesLegacy) {
                guard.edit { putString(KEY_ACTIVE_FP, nextFp) }
                return false
            }
        }
        val switched = AccountSwitchGuard.didSwitch(prev, haUrl, userId)
        if (switched) {
            sweepForHomeSwitch(context, wipeWebStorage = true)
        }
        guard.edit { putString(KEY_ACTIVE_FP, nextFp) }
        return switched
    }
}

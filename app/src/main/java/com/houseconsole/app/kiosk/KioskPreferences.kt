package com.houseconsole.app.kiosk

import android.content.Context
import android.content.SharedPreferences
import com.houseconsole.app.core.AmbientSettings
import com.houseconsole.app.core.GestureSettings
import com.houseconsole.app.core.KioskCurveConfig
import com.houseconsole.app.core.LocalAlarm
import com.houseconsole.app.core.PresenceSettings
import com.houseconsole.app.core.Secrets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import android.util.Base64
import androidx.core.content.edit

/**
 * Persists device-local Kiosk, Ambient, Alarm, Curve, Gesture, and Presence settings.
 * `kiosk_mode_enabled` defaults to `false` for phone safety.
 * Sensitive credentials (Immich API key, optional Kiosk Admin PIN hash) live in encrypted [Secrets].
 */
class KioskPreferences(context: Context, secrets: Secrets? = null) {
    private val appContext = context.applicationContext
    private val secretStore: Secrets = secrets ?: Secrets(appContext)
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private inline fun <reified T> load(key: String, default: () -> T): T {
        val raw = prefs.getString(key, null) ?: return default()
        return runCatching { json.decodeFromString<T>(raw) }.getOrElse { default() }
    }

    private inline fun <reified T> save(key: String, value: T) {
        prefs.edit { putString(key, json.encodeToString(value)) }
    }

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_KIOSK_MODE_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _keepScreenOn = MutableStateFlow(prefs.getBoolean(KEY_KEEP_SCREEN_ON, true))
    val keepScreenOn: StateFlow<Boolean> = _keepScreenOn.asStateFlow()

    private val _pinApp = MutableStateFlow(prefs.getBoolean(KEY_PIN_APP, false))
    val pinApp: StateFlow<Boolean> = _pinApp.asStateFlow()

    private val _screenHealth = MutableStateFlow(prefs.getBoolean(KEY_SCREEN_HEALTH, true))
    val screenHealth: StateFlow<Boolean> = _screenHealth.asStateFlow()

    private val _sentinelAudioAlerts = MutableStateFlow(prefs.getBoolean(KEY_SENTINEL_AUDIO_ALERTS, false))
    val sentinelAudioAlerts: StateFlow<Boolean> = _sentinelAudioAlerts.asStateFlow()

    private val _wanMonitorEnabled = MutableStateFlow(prefs.getBoolean(KEY_WAN_MONITOR_ENABLED, com.houseconsole.app.BuildConfig.KIOSK_EDITION))
    val wanMonitorEnabled: StateFlow<Boolean> = _wanMonitorEnabled.asStateFlow()

    private fun loadAmbientWithSecret(): AmbientSettings {
        var stored = load(KEY_AMBIENT) { AmbientSettings() }
        // One-time rollout: enable the new "energy" ambient screensaver for existing installs
        // that hadn't explicitly turned off all screensavers (user can still toggle it off afterward).
        if (!prefs.getBoolean(KEY_AMBIENT_ENERGY_MIGRATED, false)) {
            prefs.edit { putBoolean(KEY_AMBIENT_ENERGY_MIGRATED, true) }
            if (stored.enabledModes.isNotEmpty() && "energy" !in stored.enabledModes) {
                stored = stored.copy(enabledModes = stored.enabledModes + "energy")
                save(KEY_AMBIENT, stored.copy(immichApiKey = ""))
            }
        }
        val legacyKey = stored.immichApiKey.trim()
        val secretKey = secretStore.get(SECRET_IMMICH_API_KEY)?.trim().orEmpty()
        val effectiveKey = when {
            secretKey.isNotEmpty() -> secretKey
            legacyKey.isNotEmpty() -> {
                // One-time migration out of plaintext SharedPreferences into Android Keystore-backed Secrets
                secretStore.put(SECRET_IMMICH_API_KEY, legacyKey)
                save(KEY_AMBIENT, stored.copy(immichApiKey = ""))
                legacyKey
            }
            else -> ""
        }
        if (legacyKey.isNotEmpty() && secretKey.isNotEmpty()) {
            save(KEY_AMBIENT, stored.copy(immichApiKey = ""))
        }
        return stored.copy(immichApiKey = effectiveKey)
    }

    private val _ambient = MutableStateFlow(loadAmbientWithSecret())
    val ambient: StateFlow<AmbientSettings> = _ambient.asStateFlow()

    private val _alarms = MutableStateFlow(load(KEY_ALARMS) { emptyList<LocalAlarm>() })
    val alarms: StateFlow<List<LocalAlarm>> = _alarms.asStateFlow()

    private val _brightnessCurve = MutableStateFlow(
        load(KEY_BRIGHTNESS_CURVE) { KioskCurveConfig(enabled = false, points = KioskCurveConfig.defaultBrightnessPoints()) },
    )
    val brightnessCurve: StateFlow<KioskCurveConfig> = _brightnessCurve.asStateFlow()

    private val _volumeCurve = MutableStateFlow(
        load(KEY_VOLUME_CURVE) { KioskCurveConfig(enabled = false, points = KioskCurveConfig.defaultVolumePoints()) },
    )
    val volumeCurve: StateFlow<KioskCurveConfig> = _volumeCurve.asStateFlow()

    private val _gestures = MutableStateFlow(load(KEY_GESTURES) { GestureSettings() })
    val gestures: StateFlow<GestureSettings> = _gestures.asStateFlow()

    private val _presence = MutableStateFlow(load(KEY_PRESENCE) { PresenceSettings() })
    val presence: StateFlow<PresenceSettings> = _presence.asStateFlow()

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_KIOSK_MODE_ENABLED, false)

    fun setEnabled(value: Boolean) {
        prefs.edit { putBoolean(KEY_KIOSK_MODE_ENABLED, value) }
        _enabled.value = value
    }

    fun setKeepScreenOn(value: Boolean) {
        prefs.edit { putBoolean(KEY_KEEP_SCREEN_ON, value) }
        _keepScreenOn.value = value
    }

    fun setPinApp(value: Boolean) {
        prefs.edit { putBoolean(KEY_PIN_APP, value) }
        _pinApp.value = value
    }

    fun setScreenHealth(value: Boolean) {
        prefs.edit { putBoolean(KEY_SCREEN_HEALTH, value) }
        _screenHealth.value = value
    }

    fun setSentinelAudioAlerts(value: Boolean) {
        prefs.edit { putBoolean(KEY_SENTINEL_AUDIO_ALERTS, value) }
        _sentinelAudioAlerts.value = value
    }

    fun setWanMonitorEnabled(value: Boolean) {
        prefs.edit { putBoolean(KEY_WAN_MONITOR_ENABLED, value) }
        _wanMonitorEnabled.value = value
    }

    fun setAmbient(next: AmbientSettings) {
        val cleanKey = next.immichApiKey.trim()
        if (cleanKey.isNotEmpty()) secretStore.put(SECRET_IMMICH_API_KEY, cleanKey)
        else secretStore.delete(SECRET_IMMICH_API_KEY)
        save(KEY_AMBIENT, next.copy(immichApiKey = ""))
        _ambient.value = next.copy(immichApiKey = cleanKey)
    }

    /** Removes sensitive keys (Immich API key) on account sign-out. */
    fun clearSensitiveSecrets() {
        secretStore.delete(SECRET_IMMICH_API_KEY)
        val cur = _ambient.value
        if (cur.immichApiKey.isNotEmpty()) {
            val cleared = cur.copy(immichApiKey = "")
            save(KEY_AMBIENT, cleared)
            _ambient.value = cleared
        }
    }

    sealed interface PinVerifyResult {
        data object Success : PinVerifyResult
        data class Wrong(val attemptsRemainingBeforeLockout: Int) : PinVerifyResult
        data class Locked(val remainingSeconds: Long) : PinVerifyResult
    }

    /** Optional Kiosk Admin PIN (stored as salted SHA-256 hash in Keystore-backed [Secrets]). */
    private fun isPinConfigured(): Boolean {
        if (prefs.contains(KEY_ADMIN_PIN_CONFIGURED)) return prefs.getBoolean(KEY_ADMIN_PIN_CONFIGURED, false)
        val present = !secretStore.get(SECRET_ADMIN_PIN_HASH).isNullOrBlank()
        if (present) prefs.edit { putBoolean(KEY_ADMIN_PIN_CONFIGURED, true) }
        return present
    }

    fun hasAdminPin(): Boolean = isPinConfigured() || !secretStore.get(SECRET_ADMIN_PIN_HASH).isNullOrBlank()

    fun setAdminPin(pin: String?) {
        val clean = pin?.trim().orEmpty()
        if (clean.isEmpty()) {
            secretStore.delete(SECRET_ADMIN_PIN_HASH)
            secretStore.delete(SECRET_ADMIN_PIN_SALT)
            prefs.edit { putBoolean(KEY_ADMIN_PIN_CONFIGURED, false) }
            resetPinLockout()
            return
        }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val hashB64 = hashPin(clean, salt)
        secretStore.put(SECRET_ADMIN_PIN_SALT, saltB64)
        secretStore.put(SECRET_ADMIN_PIN_HASH, hashB64)
        prefs.edit { putBoolean(KEY_ADMIN_PIN_CONFIGURED, true) }
        resetPinLockout()
    }

    fun verifyAdminPin(pin: String): Boolean = verifyAdminPinResult(pin) is PinVerifyResult.Success

    fun verifyAdminPinResult(pin: String, nowMs: Long = System.currentTimeMillis()): PinVerifyResult {
        val lockUntil = prefs.getLong(KEY_ADMIN_PIN_LOCKOUT_UNTIL, 0L)
        if (lockUntil > nowMs) {
            return PinVerifyResult.Locked(((lockUntil - nowMs) + 999L) / 1000L)
        }
        val configured = isPinConfigured()
        val storedHash = secretStore.get(SECRET_ADMIN_PIN_HASH)
        if (storedHash == null) {
            // Fail-closed: if a PIN was configured but Keystore decryption returned null, deny entry.
            return if (configured) PinVerifyResult.Wrong(0) else PinVerifyResult.Success
        }
        val saltB64 = secretStore.get(SECRET_ADMIN_PIN_SALT) ?: return PinVerifyResult.Wrong(0)
        val salt = runCatching { Base64.decode(saltB64, Base64.NO_WRAP) }.getOrNull() ?: return PinVerifyResult.Wrong(0)
        val clean = pin.trim()
        val matched = if (storedHash.startsWith(PBKDF2_PREFIX)) {
            val expectedB64 = storedHash.removePrefix(PBKDF2_PREFIX)
            val actualB64 = Base64.encodeToString(com.houseconsole.app.ui.GuestPinSecurity.hashPinBytes(clean, salt), Base64.NO_WRAP)
            MessageDigest.isEqual(actualB64.toByteArray(Charsets.UTF_8), expectedB64.toByteArray(Charsets.UTF_8))
        } else {
            val actualLegacy = legacyHashPin(clean, salt)
            val ok = MessageDigest.isEqual(actualLegacy.toByteArray(Charsets.UTF_8), storedHash.toByteArray(Charsets.UTF_8))
            if (ok) {
                secretStore.put(SECRET_ADMIN_PIN_HASH, hashPin(clean, salt))
            }
            ok
        }
        if (matched) {
            resetPinLockout()
            return PinVerifyResult.Success
        }
        val fails = prefs.getInt(KEY_ADMIN_PIN_FAILED_ATTEMPTS, 0) + 1
        val lockMs = com.houseconsole.app.ui.GuestPinSecurity.lockoutDurationMs(fails)
        prefs.edit {
            putInt(KEY_ADMIN_PIN_FAILED_ATTEMPTS, fails)
            if (lockMs > 0L) putLong(KEY_ADMIN_PIN_LOCKOUT_UNTIL, nowMs + lockMs)
        }
        if (lockMs > 0L) {
            return PinVerifyResult.Locked((lockMs + 999L) / 1000L)
        }
        return PinVerifyResult.Wrong((com.houseconsole.app.ui.GuestPinSecurity.LOCKOUT_THRESHOLD - fails).coerceAtLeast(0))
    }

    private fun resetPinLockout() {
        prefs.edit { remove(KEY_ADMIN_PIN_FAILED_ATTEMPTS); remove(KEY_ADMIN_PIN_LOCKOUT_UNTIL) }
    }

    private fun hashPin(pin: String, salt: ByteArray): String =
        PBKDF2_PREFIX + Base64.encodeToString(com.houseconsole.app.ui.GuestPinSecurity.hashPinBytes(pin, salt), Base64.NO_WRAP)

    private fun legacyHashPin(pin: String, salt: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt)
        md.update(pin.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(md.digest(), Base64.NO_WRAP)
    }

    fun setAlarms(next: List<LocalAlarm>) {
        save(KEY_ALARMS, next)
        _alarms.value = next
        com.houseconsole.app.core.LocalAlarmScheduler.sync(appContext, next)
    }

    fun setBrightnessCurve(next: KioskCurveConfig) {
        save(KEY_BRIGHTNESS_CURVE, next)
        _brightnessCurve.value = next
    }

    fun setVolumeCurve(next: KioskCurveConfig) {
        save(KEY_VOLUME_CURVE, next)
        _volumeCurve.value = next
    }

    fun setGestures(next: GestureSettings) {
        save(KEY_GESTURES, next)
        _gestures.value = next
    }

    fun setPresence(next: PresenceSettings) {
        save(KEY_PRESENCE, next)
        _presence.value = next
    }

    companion object {
        const val PREFS_NAME = "kiosk_prefs"
        const val KEY_KIOSK_MODE_ENABLED = "kiosk_mode_enabled"
        const val KEY_KEEP_SCREEN_ON = "kiosk_keep_screen_on"
        const val KEY_PIN_APP = "kiosk_pin_app"
        const val KEY_SCREEN_HEALTH = "kiosk_screen_health"
        const val KEY_SENTINEL_AUDIO_ALERTS = "sentinel_audio_alerts"
        const val KEY_WAN_MONITOR_ENABLED = "wan_monitor_enabled"
        const val KEY_AMBIENT = "ambient_settings_v1"
        private const val KEY_AMBIENT_ENERGY_MIGRATED = "ambient_energy_seeded_v1"
        const val KEY_ALARMS = "local_alarms_v1"
        const val KEY_BRIGHTNESS_CURVE = "brightness_curve_v1"
        const val KEY_VOLUME_CURVE = "volume_curve_v1"
        const val KEY_GESTURES = "gesture_settings_v1"
        const val KEY_PRESENCE = "presence_settings_v1"
        private const val SECRET_IMMICH_API_KEY = "immich-api-key"
        private const val SECRET_ADMIN_PIN_HASH = "kiosk-admin-pin-hash"
        private const val PBKDF2_PREFIX = "pbkdf2\$210000\$"
        private const val SECRET_ADMIN_PIN_SALT = "kiosk-admin-pin-salt"
        private const val KEY_ADMIN_PIN_CONFIGURED = "kiosk_admin_pin_configured"
        private const val KEY_ADMIN_PIN_FAILED_ATTEMPTS = "kiosk_admin_pin_fails"
        private const val KEY_ADMIN_PIN_LOCKOUT_UNTIL = "kiosk_admin_pin_lock_until_ms"

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Fast synchronous check usable from services and BroadcastReceivers. */
        fun isEnabled(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_KIOSK_MODE_ENABLED, false)

        fun isKeepScreenOn(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_KEEP_SCREEN_ON, true)

        fun isPinAppEnabled(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_PIN_APP, false)

        fun isScreenHealthEnabled(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SCREEN_HEALTH, true)

        fun readPresence(context: Context): PresenceSettings {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_PRESENCE, null) ?: return PresenceSettings()
            return runCatching { json.decodeFromString<PresenceSettings>(raw) }.getOrElse { PresenceSettings() }
        }
    }
}

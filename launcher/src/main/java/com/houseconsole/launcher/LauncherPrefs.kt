package com.houseconsole.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * Shared preferences and package resolution helpers for the 3-tile Wall Launcher.
 */
object LauncherPrefs {
    private const val PREFS_NAME = "wall_launcher_prefs"
    private const val KEY_IDLE_SECONDS = "idle_seconds"
    private const val KEY_RETURN_FROM_OTHER_APPS = "return_from_other_apps"
    private const val KEY_WAIT_WHILE_MUSIC = "wait_while_music_plays"
    private const val KEY_ADMIN_PIN_HASH = "admin_pin_hash"
    private const val KEY_ADMIN_PIN_SALT = "admin_pin_salt"
    private const val KEY_ADMIN_PIN_CONFIGURED = "admin_pin_configured"
    private const val KEY_ADMIN_FAILS = "admin_pin_fails"
    private const val KEY_ADMIN_LOCK_UNTIL = "admin_pin_lock_until"
    private const val KEYSTORE_ALIAS = "house_launcher_admin_pin_aes"
    private const val PBKDF2_PREFIX = "pbkdf2:"
    private const val GCM_PREFIX = "gcm:"
    private const val PBKDF2_ITERATIONS = 210_000
    private const val PBKDF2_KEY_BITS = 256
    private val pinExecutor: java.util.concurrent.ExecutorService by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor()
    }

    const val PKG_HOME_ASSISTANT = "io.homeassistant.companion.android"
    const val PKG_YOUTUBE_MUSIC = "com.google.android.apps.youtube.music"
    const val PKG_ANDROID_SETTINGS = "com.android.settings"
    const val PKG_PLAY_STORE = "com.android.vending"

    /** Packages that should NEVER be interrupted by idle auto-return (admin tools). */
    val NEVER_INTERRUPT_PACKAGES = setOf(
        PKG_ANDROID_SETTINGS,
        PKG_PLAY_STORE,
        "com.android.chrome",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.systemui",
    )

    fun idleSeconds(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_IDLE_SECONDS, 30)

    fun setIdleSeconds(context: Context, seconds: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_IDLE_SECONDS, seconds.coerceAtLeast(0)).apply()
    }

    fun returnFromOtherApps(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_RETURN_FROM_OTHER_APPS, true)

    fun setReturnFromOtherApps(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_RETURN_FROM_OTHER_APPS, enabled).apply()
    }

    fun waitWhileMusicPlays(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_WAIT_WHILE_MUSIC, false)

    fun setWaitWhileMusicPlays(context: Context, wait: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_WAIT_WHILE_MUSIC, wait).apply()
    }

    fun hasAdminPin(context: Context): Boolean {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return p.getBoolean(KEY_ADMIN_PIN_CONFIGURED, false) || !p.getString(KEY_ADMIN_PIN_HASH, null).isNullOrBlank()
    }

    fun setAdminPinAsync(context: Context, pin: String?, onDone: (Boolean) -> Unit) {
        val appCtx = context.applicationContext
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        pinExecutor.execute {
            val saved = setAdminPin(appCtx, pin)
            handler.post { onDone(saved) }
        }
    }

    fun verifyAdminPinAsync(context: Context, candidate: String, onResult: (String?) -> Unit) {
        val appCtx = context.applicationContext
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        pinExecutor.execute {
            val err = verifyAdminPin(appCtx, candidate)
            handler.post { onResult(err) }
        }
    }

    fun setAdminPin(context: Context, pin: String?): Boolean {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val clean = pin?.trim().orEmpty()
        if (clean.isEmpty()) {
            p.edit()
                .remove(KEY_ADMIN_PIN_CONFIGURED)
                .remove(KEY_ADMIN_PIN_HASH)
                .remove(KEY_ADMIN_PIN_SALT)
                .remove(KEY_ADMIN_FAILS)
                .remove(KEY_ADMIN_LOCK_UNTIL)
                .apply()
            return true
        }
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val hashB64 = PBKDF2_PREFIX + android.util.Base64.encodeToString(pbkdf2Pin(clean, salt), android.util.Base64.NO_WRAP)
        val saltB64 = android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP)
        val sealedSalt = sealSecret(saltB64) ?: return false
        val sealedHash = sealSecret(hashB64) ?: return false
        p.edit()
            .putBoolean(KEY_ADMIN_PIN_CONFIGURED, true)
            .putString(KEY_ADMIN_PIN_SALT, sealedSalt)
            .putString(KEY_ADMIN_PIN_HASH, sealedHash)
            .remove(KEY_ADMIN_FAILS)
            .remove(KEY_ADMIN_LOCK_UNTIL)
            .apply()
        return true
    }

    /** Returns null on success, or an error message if incorrect/locked out. */
    fun verifyAdminPin(context: Context, candidate: String): String? {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lockUntil = p.getLong(KEY_ADMIN_LOCK_UNTIL, 0L)
        if (lockUntil > now) {
            val sec = ((lockUntil - now) + 999L) / 1000L
            return "Too many tries. Wait ${sec}s."
        }
        if (!hasAdminPin(context)) return null
        val rawHash = p.getString(KEY_ADMIN_PIN_HASH, null) ?: return "PIN error"
        val rawSalt = p.getString(KEY_ADMIN_PIN_SALT, null) ?: return "PIN error"
        val unsealedHash = unsealSecret(rawHash) ?: return "Security keystore unavailable — clear launcher data to reset PIN"
        val unsealedSalt = unsealSecret(rawSalt) ?: return "Security keystore unavailable — clear launcher data to reset PIN"
        val salt = runCatching { android.util.Base64.decode(unsealedSalt, android.util.Base64.NO_WRAP) }.getOrNull() ?: return "PIN error"
        val clean = candidate.trim()
        val matched = if (unsealedHash.startsWith(PBKDF2_PREFIX)) {
            val expected = runCatching {
                android.util.Base64.decode(unsealedHash.removePrefix(PBKDF2_PREFIX), android.util.Base64.NO_WRAP)
            }.getOrNull() ?: return "PIN error"
            val actual = pbkdf2Pin(clean, salt)
            java.security.MessageDigest.isEqual(actual, expected)
        } else {
            val expectedLegacy = runCatching { android.util.Base64.decode(unsealedHash, android.util.Base64.NO_WRAP) }.getOrNull() ?: return "PIN error"
            val actualLegacy = legacySha256Pin(clean, salt)
            val ok = java.security.MessageDigest.isEqual(actualLegacy, expectedLegacy)
            if (ok) {
                // Transparently upgrade legacy SHA-256 PINs to Keystore-sealed PBKDF2 on verify.
                setAdminPin(context, clean)
            }
            ok
        }
        if (matched) {
            p.edit().remove(KEY_ADMIN_FAILS).remove(KEY_ADMIN_LOCK_UNTIL).apply()
            return null
        }
        val fails = p.getInt(KEY_ADMIN_FAILS, 0) + 1
        val ed = p.edit().putInt(KEY_ADMIN_FAILS, fails)
        if (fails >= 5) {
            val lockMs = (30_000L shl (fails - 5).coerceAtMost(4)).coerceAtMost(300_000L)
            ed.putLong(KEY_ADMIN_LOCK_UNTIL, now + lockMs).apply()
            return "Too many tries. Locked for ${lockMs / 1000}s."
        }
        ed.apply()
        return "Incorrect PIN"
    }

    internal fun pbkdf2Pin(pin: String, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, iterations, PBKDF2_KEY_BITS)
        return try {
            javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun legacySha256Pin(pin: String, salt: ByteArray): ByteArray {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update(salt)
        md.update(pin.toByteArray(Charsets.UTF_8))
        return md.digest()
    }

    private fun getOrCreateKeystoreKey(): javax.crypto.SecretKey {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEYSTORE_ALIAS, null) as? java.security.KeyStore.SecretKeyEntry)?.secretKey?.let { return it }
        val gen = javax.crypto.KeyGenerator.getInstance(
            android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore",
        )
        gen.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun sealSecret(plain: String): String? = runCatching {
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, getOrCreateKeystoreKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + iv.size + ct.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(ct, 0, packed, 1 + iv.size, ct.size)
        GCM_PREFIX + android.util.Base64.encodeToString(packed, android.util.Base64.NO_WRAP)
    }.getOrNull()

    private fun unsealSecret(stored: String): String? {
        if (!stored.startsWith(GCM_PREFIX)) return stored
        return runCatching {
            val packed = android.util.Base64.decode(stored.removePrefix(GCM_PREFIX), android.util.Base64.NO_WRAP)
            if (packed.size < 14) return null
            val ivLen = packed[0].toInt() and 0xFF
            if (ivLen !in 12..16 || packed.size <= 1 + ivLen) return null
            val iv = packed.copyOfRange(1, 1 + ivLen)
            val ct = packed.copyOfRange(1 + ivLen, packed.size)
            val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = (ks.getEntry(KEYSTORE_ALIAS, null) as? java.security.KeyStore.SecretKeyEntry)?.secretKey ?: return null
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    /** Resolves the installed House Console package (release first, fallback to `.debug`). */
    fun resolveHousePackage(context: Context): String {
        val pm = context.packageManager
        val primary = BuildConfig.HOUSE_APP_ID
        if (isInstalled(pm, primary)) return primary
        val debugPkg = "$primary.debug"
        if (isInstalled(pm, debugPkg)) return debugPkg
        return primary
    }

    fun isInstalled(pm: PackageManager, pkg: String): Boolean =
        runCatching { pm.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)

    fun launchPackage(context: Context, pkg: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun launchHouseConsole(context: Context): Boolean =
        launchPackage(context, resolveHousePackage(context))
}

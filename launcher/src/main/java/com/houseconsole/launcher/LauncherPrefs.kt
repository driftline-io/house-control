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
    private const val KEY_ADMIN_FAILS = "admin_pin_fails"
    private const val KEY_ADMIN_LOCK_UNTIL = "admin_pin_lock_until"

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

    fun hasAdminPin(context: Context): Boolean =
        !context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_ADMIN_PIN_HASH, null).isNullOrBlank()

    fun setAdminPin(context: Context, pin: String?) {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val clean = pin?.trim().orEmpty()
        if (clean.isEmpty()) {
            p.edit()
                .remove(KEY_ADMIN_PIN_HASH)
                .remove(KEY_ADMIN_PIN_SALT)
                .remove(KEY_ADMIN_FAILS)
                .remove(KEY_ADMIN_LOCK_UNTIL)
                .apply()
            return
        }
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val hash = sha256Pin(clean, salt)
        p.edit()
            .putString(KEY_ADMIN_PIN_SALT, android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP))
            .putString(KEY_ADMIN_PIN_HASH, android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP))
            .remove(KEY_ADMIN_FAILS)
            .remove(KEY_ADMIN_LOCK_UNTIL)
            .apply()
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
        val expectedB64 = p.getString(KEY_ADMIN_PIN_HASH, null) ?: return null
        val saltB64 = p.getString(KEY_ADMIN_PIN_SALT, null) ?: return "PIN error"
        val expected = runCatching { android.util.Base64.decode(expectedB64, android.util.Base64.NO_WRAP) }.getOrNull() ?: return "PIN error"
        val salt = runCatching { android.util.Base64.decode(saltB64, android.util.Base64.NO_WRAP) }.getOrNull() ?: return "PIN error"
        val actual = sha256Pin(candidate.trim(), salt)
        if (java.security.MessageDigest.isEqual(actual, expected)) {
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

    private fun sha256Pin(pin: String, salt: ByteArray): ByteArray {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update(salt)
        md.update(pin.toByteArray(Charsets.UTF_8))
        return md.digest()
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

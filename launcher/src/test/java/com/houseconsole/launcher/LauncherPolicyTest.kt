package com.houseconsole.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherPolicyTest {
    @Test
    fun neverInterruptPackagesProtectAdminAndSystemTools() {
        assertTrue(LauncherPrefs.PKG_ANDROID_SETTINGS in LauncherPrefs.NEVER_INTERRUPT_PACKAGES)
        assertTrue(LauncherPrefs.PKG_PLAY_STORE in LauncherPrefs.NEVER_INTERRUPT_PACKAGES)
        assertTrue("com.android.chrome" in LauncherPrefs.NEVER_INTERRUPT_PACKAGES)
        assertTrue("com.android.packageinstaller" in LauncherPrefs.NEVER_INTERRUPT_PACKAGES)
        assertTrue("com.google.android.packageinstaller" in LauncherPrefs.NEVER_INTERRUPT_PACKAGES)
        assertTrue("com.android.permissioncontroller" in LauncherPrefs.NEVER_INTERRUPT_PACKAGES)
        assertTrue("com.google.android.permissioncontroller" in LauncherPrefs.NEVER_INTERRUPT_PACKAGES)
        assertTrue("com.android.systemui" in LauncherPrefs.NEVER_INTERRUPT_PACKAGES)
    }

    @Test
    fun neverInterruptPackagesDoNotBlockKioskOrMediaApps() {
        assertFalse(LauncherPrefs.PKG_HOME_ASSISTANT in LauncherPrefs.NEVER_INTERRUPT_PACKAGES)
        assertFalse(LauncherPrefs.PKG_YOUTUBE_MUSIC in LauncherPrefs.NEVER_INTERRUPT_PACKAGES)
    }

    @Test
    fun launcherPackageConstantsAreValidAndroidIds() {
        val pkgRegex = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")
        val all = LauncherPrefs.NEVER_INTERRUPT_PACKAGES + setOf(
            LauncherPrefs.PKG_HOME_ASSISTANT,
            LauncherPrefs.PKG_YOUTUBE_MUSIC,
        )
        all.forEach { pkg ->
            assertTrue("Invalid Android package id: $pkg", pkgRegex.matches(pkg))
        }
    }
}

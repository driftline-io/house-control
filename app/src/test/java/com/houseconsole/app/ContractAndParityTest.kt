package com.houseconsole.app

import com.houseconsole.app.core.SignOutScopeManifest
import com.houseconsole.app.ha.LanPairingManager
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.ui.MdiIcons
import com.houseconsole.app.ui.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ContractAndParityTest {

    private fun mainSrcRoot(): File {
        val candidates = listOf(
            File("src/main/java/com/houseconsole/app"),
            File("app/src/main/java/com/houseconsole/app"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/java/com/houseconsole/app from ${File(".").absolutePath}")
    }

    @Test
    fun mdiIconsCoverage_everyStaticIconNameIsRegistered() {
        Tab.entries.forEach { tab ->
            assertTrue("Tab ${tab.name} uses unknown mdi icon '${tab.mdi}'", MdiIcons.has(tab.mdi))
        }
        val iconCallRegex = Regex("""(?:MdiIcon|MdiIcons\.of)\(\s*"([a-z0-9-]+)"\s*[,)]""")
        val missing = mutableListOf<String>()
        mainSrcRoot().walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                iconCallRegex.findAll(text).forEach { m ->
                    val name = m.groupValues[1]
                    if (!MdiIcons.has(name)) {
                        missing += "${file.name}:$name"
                    }
                }
            }
        assertTrue("Missing MdiIcons entries: $missing", missing.isEmpty())
    }

    @Test
    fun signOutScopeManifest_coversEverySharedPreferencesAndFilesDirPath() {
        val trackedPrefs = SignOutScopeManifest.allDeclaredPrefsNames() + "account_guard"
        val constPrefsRegex = Regex("""\b(?:const\s+)?val\s+(PREFS(?:_NAME)?)\s*=\s*"([^"]+)"""")
        val callPrefsRegex = Regex("""getSharedPreferences\(\s*([^,\s)]+)\s*,""")
        val unaccounted = mutableListOf<String>()

        mainSrcRoot().walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                val localConsts = constPrefsRegex.findAll(text).associate { it.groupValues[1] to it.groupValues[2] }
                callPrefsRegex.findAll(text).forEach { m ->
                    val rawArg = m.groupValues[1]
                    val resolvedName = when {
                        rawArg.startsWith("\"") && rawArg.endsWith("\"") -> rawArg.removeSurrounding("\"")
                        else -> localConsts[rawArg]
                    }
                    if (!resolvedName.isNullOrBlank() && resolvedName !in trackedPrefs) {
                        unaccounted += "${file.name}:$resolvedName"
                    }
                }
            }
        assertTrue("Unaccounted SharedPreferences files not in SignOutScopeManifest: $unaccounted", unaccounted.isEmpty())

        assertTrue("floorplans" in SignOutScopeManifest.FILES_DIRS_TO_DELETE)
        assertTrue("telemetry" in SignOutScopeManifest.FILES_DIRS_TO_DELETE)
        assertTrue("doorbell_snapshots" in SignOutScopeManifest.FILES_DIRS_TO_DELETE)
        assertTrue("rooms_fingerprint.json" in SignOutScopeManifest.FILES_TO_DELETE)
        assertTrue("overview-3d.jpg" in SignOutScopeManifest.FILES_TO_DELETE)
        assertTrue("home_tz.txt" in SignOutScopeManifest.FILES_TO_DELETE)
        assertTrue("home_units.json" in SignOutScopeManifest.FILES_TO_DELETE)
        assertTrue("family-gps-buffer.json" in SignOutScopeManifest.FILES_TO_DELETE)
    }

    @Test
    fun roleSafeInviteBundlesNeverExportAdminTokensExceptMyDevice() {
        val cfg = AppConfig(homeName = "Cedar House", haLocalUrl = "http://192.168.1.50:8123", enable3d = true)
        listOf(
            LanPairingManager.ROLE_ADULT,
            LanPairingManager.ROLE_KID,
            LanPairingManager.ROLE_SENIOR,
            LanPairingManager.ROLE_GUEST,
        ).forEach { role ->
            val bundle = LanPairingManager.buildInviteBundle(cfg, role, llatToken = "secret-llat", refreshToken = "secret-ref")
            assertNull("Role $role must not leak llatToken", bundle.llatToken)
            assertNull("Role $role must not leak refreshToken", bundle.refreshToken)
            assertEquals(AppConfig.AUTH_OAUTH, bundle.authMode)
            assertFalse(bundle.recommendedKidMode && role != LanPairingManager.ROLE_KID)
        }
        val own = LanPairingManager.buildInviteBundle(cfg, LanPairingManager.ROLE_ADMIN_DEVICE, llatToken = "secret-llat", refreshToken = "secret-ref")
        assertNotNull(own.llatToken)
        assertNotNull(own.refreshToken)
    }

    @Test
    fun coreHaProtocolMatchesSharedContractFixture() {
        val raw = java.io.File("../shared-contracts/fixtures/core_contracts.json")
            .takeIf { it.exists() }
            ?: java.io.File("shared-contracts/fixtures/core_contracts.json")
        val text = raw.readText()
        assertTrue(text.contains(com.houseconsole.core.ha.HouseControlProtocol.CMD_SUBSCRIBE))
        com.houseconsole.core.ha.HouseControlProtocol.TRACKED_SECTIONS.forEach { sec ->
            assertTrue("Missing tracked section $sec", text.contains("\"$sec\""))
        }
        com.houseconsole.core.ha.HouseControlProtocol.EXPECTED_CAPABILITIES.forEach { cap ->
            assertTrue("Missing capability $cap", text.contains("\"$cap\""))
        }
        assertTrue(text.contains("\"protocolVersion\": \"${com.houseconsole.core.ha.HouseControlProtocol.PROTOCOL_VERSION}\""))
        assertTrue(text.contains("\"minClientProtocol\": \"${com.houseconsole.core.ha.HouseControlProtocol.MIN_CLIENT_PROTOCOL}\""))
        listOf("moduleVisibility", "alarmCountdown", "virtualPowerCost", "rtcLocalHostChecks", "charmAmbilightContract").forEach { key ->
            assertTrue("Missing fixture section $key", text.contains("\"$key\""))
        }
    }
}

package com.houseconsole.app

import android.app.Activity
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.put
import java.io.File

internal suspend fun performHouseSignOut(activity: Activity, house: HouseApp, filesDir: File) {
    com.houseconsole.app.core.LocalMcpGateway.stop()
    runCatching { com.houseconsole.app.family.FamilyTrackerService.stop(activity) }
    runCatching { com.houseconsole.app.doorbell.DoorbellListenerService.stop(activity) }
    runCatching { com.houseconsole.app.doorbell.DoorbellPushClient.unregister(activity) }
    runCatching { house.lanPeers.stop() }
    runCatching { house.musicAssistant.disconnect() }
    runCatching { house.wled.stopDiscovery() }
    runCatching { house.tlsManager.pinStore.clearInMemory() }
    runCatching { house.optimisticOverlay.clear() }
    com.houseconsole.app.core.WeatherEnsembleClient.clearCache()
    com.houseconsole.app.ui.CameraStreamPool.releaseAll()
    com.houseconsole.app.ui.clearMediaArtworkCache()
    house.assistant.clearLocalData()
    house.wearSync.clearWatchCredentials()
    house.ha.clearAllLocalData()
    house.auth.signOut()
    house.kioskPrefs.clearSensitiveSecrets()
    house.familyLocator.clearLocalData()
    house.config.clearHouseholdDataOnSignOut()
    com.houseconsole.app.ui.GuestModeStore(activity, house.secrets).clear()
    com.houseconsole.app.core.SignOutSweeper.sweep(activity, filesDir)
}

internal fun performMultiHomeSwitch(
    activity: Activity,
    house: HouseApp,
    filesDir: File,
    profile: com.houseconsole.app.core.HomeProfile,
): String? {
    val prevId = house.config.current.activeHomeId.ifBlank { "primary" }
    val switchedToken = house.auth.activateHomeProfileToken(prevId, profile.id)
    if (!switchedToken && profile.id != prevId) {
        return "No access token stored for ${profile.name} — add or re-save this home."
    }
    com.houseconsole.app.core.LocalMcpGateway.stop()
    runCatching { house.musicAssistant.disconnect() }
    runCatching { house.optimisticOverlay.clear() }
    com.houseconsole.app.core.WeatherEnsembleClient.clearCache()
    runCatching { house.assistant.clearLocalData() }
    com.houseconsole.app.ui.clearMediaArtworkCache()
    house.ha.clearAllLocalData()
    com.houseconsole.app.ui.GuestModeStore(activity, house.secrets).clear()
    com.houseconsole.app.core.SignOutSweeper.sweepForHomeSwitch(activity, filesDir)
    house.config.update { cur ->
        val ensuredList = if (cur.savedHomes.any { it.id == prevId }) cur.savedHomes else {
            cur.savedHomes + com.houseconsole.app.core.HomeProfile(
                id = prevId,
                name = cur.homeName.ifBlank { "Primary Home" },
                role = "primary",
                haLocalUrl = cur.haLocalUrl,
                haRemoteUrl = cur.haRemoteUrl,
            )
        }
        cur.copy(
            activeHomeId = profile.id,
            homeName = profile.name,
            haLocalUrl = profile.haLocalUrl,
            haRemoteUrl = profile.haRemoteUrl,
            savedHomes = ensuredList,
            entities = com.houseconsole.app.core.EntityConfig(),
            lastSyncedConfigAt = 0L,
            musicAssistantEnabled = false,
            musicAssistantUrl = "",
            weatherEnsembleEnabled = false,
        )
    }
    com.houseconsole.app.core.Endpoints.reset()
    house.ha.reconnect()
    return null
}

internal fun syncPoliciesToHaBrain(
    house: HouseApp,
    scope: CoroutineScope,
    policies: List<com.houseconsole.app.core.UserAccessPolicy>,
) {
    if (!house.ha.haBrainActive.value || !house.ha.isAdmin.value) return
    val json = kotlinx.serialization.json.Json { encodeDefaults = true; ignoreUnknownKeys = true }
    val arr = kotlinx.serialization.json.buildJsonArray {
        policies.forEach { p ->
            add(json.encodeToJsonElement(com.houseconsole.app.core.UserAccessPolicy.serializer(), p))
        }
    }
    val payload = kotlinx.serialization.json.buildJsonObject {
        put("patch", kotlinx.serialization.json.buildJsonObject {
            put("user_access_policies", arr)
        })
    }
    scope.launch {
        runCatching {
            house.ha.callHaBrain(com.houseconsole.core.ha.HouseControlProtocol.CMD_UPDATE_CONFIG, payload)
        }
    }
}

internal fun launchMainLearningCall(
    activity: Activity,
    scope: CoroutineScope,
    label: String,
    block: suspend () -> Unit,
) {
    scope.launch {
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            android.util.Log.w("HouseApp", "Learning $label failed: ${t.message}", t)
            Toast.makeText(activity, t.message ?: "$label failed", Toast.LENGTH_SHORT).show()
        }
    }
}

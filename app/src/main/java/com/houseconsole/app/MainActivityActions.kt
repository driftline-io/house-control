package com.houseconsole.app

import android.app.Activity
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

internal suspend fun performHouseSignOut(activity: Activity, house: HouseApp, filesDir: File) {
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

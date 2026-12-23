package com.houseconsole.wear

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.houseconsole.wear.core.WearConfigStore
import com.houseconsole.wear.core.WearHaClient
import com.houseconsole.wear.core.WearPhoneSyncListener
import com.houseconsole.wear.core.WearSecrets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class WearHouseApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val secrets by lazy { WearSecrets(this) }
    val store by lazy { WearConfigStore(this, secrets) }
    val ha by lazy { WearHaClient(scope, store) }

    private val _doorbellAlert = MutableStateFlow<com.houseconsole.wear.core.WearDoorbellAlert?>(null)
    val doorbellAlert: StateFlow<com.houseconsole.wear.core.WearDoorbellAlert?> = _doorbellAlert.asStateFlow()

    fun reportDoorbellAlert(alert: com.houseconsole.wear.core.WearDoorbellAlert) {
        _doorbellAlert.value = alert
    }

    fun dismissDoorbellAlert() {
        _doorbellAlert.value = null
    }

    override fun onCreate() {
        super.onCreate()
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        if (store.hasCredentials() && store.currentConfig.hasHaUrl) {
                            ha.reconnect()
                        }
                    }
                },
            )
        }
        if (store.hasCredentials() && store.currentConfig.hasHaUrl) {
            ha.start()
        } else {
            scope.launch { WearPhoneSyncListener.requestSyncFromPhone(this@WearHouseApp) }
        }
    }
}

val Context.wearApp: WearHouseApp get() = applicationContext as WearHouseApp

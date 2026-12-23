package com.houseconsole.tv

import android.app.Application
import android.content.Context
import com.houseconsole.tv.core.TvConfigStore
import com.houseconsole.tv.core.TvHaClient
import com.houseconsole.tv.core.TvSecrets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class TvHouseApp : Application() {
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var secrets: TvSecrets
        private set
    lateinit var store: TvConfigStore
        private set
    lateinit var ha: TvHaClient
        private set

    override fun onCreate() {
        super.onCreate()
        secrets = TvSecrets(this)
        store = TvConfigStore(this, secrets)
        ha = TvHaClient(scope, store)
        if (store.signedIn.value) {
            ha.start()
        }
    }
}

val Context.tvApp: TvHouseApp
    get() = applicationContext as TvHouseApp

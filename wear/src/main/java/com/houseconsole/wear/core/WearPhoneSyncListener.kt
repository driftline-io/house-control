package com.houseconsole.wear.core

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.houseconsole.wear.BuildConfig
import com.houseconsole.wear.wearApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Receives automatic encrypted credential & glance syncs from the paired Android phone over
 * Google Play Services Wearable Data Layer.
 */
class WearPhoneSyncListener : WearableListenerService() {
    private val json = Json { ignoreUnknownKeys = true }

    override fun onMessageReceived(event: MessageEvent) {
        val raw = runCatching { String(event.data, Charsets.UTF_8) }.getOrNull() ?: return
        when (event.path) {
            WearSyncContract.PATH_CREDENTIALS_MSG -> handleCredentialsJson(raw)
            WearSyncContract.PATH_DOORBELL_MSG -> handleDoorbellJson(raw)
        }
    }

    private fun handleDoorbellJson(raw: String) {
        val alert = runCatching { json.decodeFromString<WearDoorbellAlert>(raw) }.getOrNull() ?: return
        val app = applicationContext.wearApp
        app.reportDoorbellAlert(alert)
        val launch = android.content.Intent(this, com.houseconsole.wear.WearMainActivity::class.java).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(com.houseconsole.wear.WearMainActivity.EXTRA_ROUTE, "doorbell")
        }
        runCatching { startActivity(launch) }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        try {
            for (ev in dataEvents) {
                if (ev.type != DataEvent.TYPE_CHANGED) continue
                val path = ev.dataItem.uri.path ?: continue
                val map = DataMapItem.fromDataItem(ev.dataItem).dataMap
                val raw = map.getString(WearSyncContract.KEY_PAYLOAD) ?: continue
                when (path) {
                    WearSyncContract.PATH_CREDENTIALS_DATA -> handleCredentialsJson(raw)
                    WearSyncContract.PATH_GLANCE_DATA -> handleGlanceJson(raw)
                }
            }
        } finally {
            dataEvents.release()
        }
    }

    private fun handleCredentialsJson(raw: String) {
        val payload = runCatching { json.decodeFromString<WearCredentialPayload>(raw) }.getOrNull() ?: return
        val app = applicationContext.wearApp
        val currentTs = app.store.currentConfig.lastSyncedAtMs
        if (payload.issuedAtMs > 0L && currentTs > 0L && payload.issuedAtMs < currentTs) {
            return
        }
        if (payload.signedOut) {
            app.ha.stopAndClear()
            app.store.clearCredentials()
            return
        }
        if (app.store.applySyncedCredentials(payload)) {
            app.ha.reconnect()
        }
    }

    private fun handleGlanceJson(raw: String) {
        val glance = runCatching { json.decodeFromString<WearGlanceSnapshot>(raw) }.getOrNull() ?: return
        val app = applicationContext.wearApp
        if (glance.updatedAtMs >= app.store.currentGlance.updatedAtMs) {
            app.store.saveGlance(glance)
        }
    }

    companion object {
        private const val TAG = "WearPhoneSync"
        private val json = Json { ignoreUnknownKeys = true }

        /** Pulls any already-queued DataItem credentials/glance and requests an immediate phone sync. */
        suspend fun requestSyncFromPhone(context: Context): Result<Int> = withContext(Dispatchers.IO) {
            val app = context.applicationContext.wearApp
            runCatching {
                // 1. Check queued DataItems first (works even if phone isn't actively awake)
                val items = Wearable.getDataClient(context)
                    .getDataItems(Uri.parse("wear://*/house/"), DataClient.FILTER_PREFIX)
                    .await()
                try {
                    for (item in items) {
                        val path = item.uri.path ?: continue
                        val raw = DataMapItem.fromDataItem(item).dataMap.getString(WearSyncContract.KEY_PAYLOAD) ?: continue
                        if (path == WearSyncContract.PATH_CREDENTIALS_DATA) {
                            runCatching { json.decodeFromString<WearCredentialPayload>(raw) }.getOrNull()?.let { payload ->
                                val curTs = app.store.currentConfig.lastSyncedAtMs
                                if (payload.issuedAtMs > 0L && curTs > 0L && payload.issuedAtMs < curTs) {
                                    // Ignore stale queued DataItem
                                } else if (payload.signedOut) {
                                    app.ha.stopAndClear()
                                    app.store.clearCredentials()
                                } else if (app.store.applySyncedCredentials(payload)) {
                                    app.ha.reconnect()
                                }
                            }
                        } else if (path == WearSyncContract.PATH_GLANCE_DATA) {
                            runCatching { json.decodeFromString<WearGlanceSnapshot>(raw) }.getOrNull()?.let { snap ->
                                if (snap.updatedAtMs >= app.store.currentGlance.updatedAtMs) {
                                    app.store.saveGlance(snap)
                                }
                            }
                        }
                    }
                } finally {
                    items.release()
                }
                // 2. Ask all connected phone nodes to push fresh credentials right now
                val nodes = Wearable.getNodeClient(context).connectedNodes.await()
                var sent = 0
                for (node in nodes) {
                    runCatching {
                        Wearable.getMessageClient(context).sendMessage(
                            node.id,
                            WearSyncContract.PATH_REQUEST_SYNC,
                            ByteArray(0),
                        ).await()
                        sent++
                    }
                }
                sent
            }.onFailure {
                if (BuildConfig.DEBUG) Log.w(TAG, "requestSyncFromPhone: ${it.message}")
            }
        }
    }
}

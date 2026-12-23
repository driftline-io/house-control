package com.houseconsole.wear

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.houseconsole.app.house
import kotlinx.coroutines.launch

/**
 * Responds to Wear OS watch sync requests (`/house/request_sync`) by immediately pushing
 * encrypted Home Assistant credentials and the latest glance snapshot from the phone.
 */
class WearSyncListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path == WearSyncContract.PATH_REQUEST_SYNC) {
            val app = applicationContext.house
            app.scope.launch {
                app.wearSync.syncCredentialsNow(reason = "watch_request")
            }
        }
    }
}

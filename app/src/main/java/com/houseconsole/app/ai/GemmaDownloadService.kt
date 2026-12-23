package com.houseconsole.app.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.houseconsole.app.MainActivity
import com.houseconsole.app.R
import com.houseconsole.app.house
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps multi-GB Gemma model downloads alive when the user switches apps
 * or the screen turns off (preventing Android's background network socket freeze / ECONNABORTED).
 */
class GemmaDownloadService : Service() {

    companion object {
        private const val CHANNEL = "gemma_model_download"
        private const val NOTIF_ID = 4722
        private const val ACTION_START = "com.houseconsole.app.ai.ACTION_START_DOWNLOAD"
        private const val ACTION_CANCEL = "com.houseconsole.app.ai.ACTION_CANCEL_DOWNLOAD"
        private const val EXTRA_MODEL_NAME = "model_name"

        fun start(context: Context, modelName: String) {
            val app = context.applicationContext
            val intent = Intent(app, GemmaDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MODEL_NAME, modelName)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(intent)
                else app.startService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching { context.applicationContext.stopService(Intent(context.applicationContext, GemmaDownloadService::class.java)) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watchJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var currentModelName: String = "Gemma model"
    private var lastNotifyMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            house.gemma.cancelDownload()
            stopSelfCleanly()
            return START_NOT_STICKY
        }
        currentModelName = intent?.getStringExtra(EXTRA_MODEL_NAME)?.takeIf { it.isNotBlank() } ?: currentModelName
        ensureChannel()
        val initial = buildNotification(
            title = "Downloading $currentModelName",
            text = "Starting download…",
            progressPermille = -1,
        )
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, initial)
            }
        }
        acquireLocks()
        watchProgress()
        return START_NOT_STICKY
    }

    private fun watchProgress() {
        if (watchJob?.isActive == true) return
        watchJob = serviceScope.launch {
            val mgr = getSystemService(NotificationManager::class.java)
            house.gemma.downloadState.collect { st ->
                when (st) {
                    is OnDeviceGemmaManager.DownloadState.Downloading -> {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastNotifyMs < 900L && st.statusNote == null) return@collect
                        lastNotifyMs = now
                        val name = GemmaModelCatalog.byId(st.modelId)?.name ?: currentModelName
                        val doneGb = "%.2f".format(st.bytesRead / 1e9)
                        val totGb = "%.2f".format(st.totalBytes / 1e9)
                        val speed = if (st.bytesPerSec > 0L) " · ${"%.1f".format(st.bytesPerSec / 1e6)} MB/s" else ""
                        val detail = st.statusNote ?: "$doneGb / $totGb GB$speed"
                        val permille = if (st.totalBytes > 0L) ((st.bytesRead * 1000L) / st.totalBytes).toInt().coerceIn(0, 1000) else -1
                        mgr?.notify(NOTIF_ID, buildNotification("Downloading $name", detail, permille))
                    }
                    is OnDeviceGemmaManager.DownloadState.Importing -> {
                        mgr?.notify(NOTIF_ID, buildNotification("Importing ${st.fileName}", "Copying into app storage…", -1))
                    }
                    is OnDeviceGemmaManager.DownloadState.Idle,
                    is OnDeviceGemmaManager.DownloadState.Error,
                    -> {
                        if (!house.gemma.isTransferActive()) {
                            stopSelfCleanly()
                        }
                    }
                }
            }
        }
    }

    private fun stopSelfCleanly() {
        releaseLocks()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
            else @Suppress("DEPRECATION") stopForeground(true)
        }
        stopSelf()
    }

    private fun acquireLocks() {
        runCatching {
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HouseConsole:GemmaDownload")?.apply {
                    setReferenceCounted(false)
                    acquire(45L * 60L * 1000L)
                }
            }
        }
        runCatching {
            if (wifiLock?.isHeld != true) {
                val wm = applicationContext.getSystemService(WifiManager::class.java)
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLock = wm?.createWifiLock(mode, "HouseConsole:GemmaDownloadWifi")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wifiLock = null
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL, "On-Device AI model download", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progress while downloading on-device Gemma AI models"
                    setShowBadge(false)
                },
            )
        }
    }

    private fun buildNotification(title: String, text: String, progressPermille: Int): Notification {
        val openPi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelPi = PendingIntent.getService(
            this, 1,
            Intent(this, GemmaDownloadService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_brand_mark)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPi)
            .setProgress(1000, progressPermille.coerceAtLeast(0), progressPermille < 0)
            .addAction(0, "Cancel", cancelPi)
            .build()
    }

    override fun onDestroy() {
        watchJob?.cancel()
        serviceScope.cancel()
        releaseLocks()
        super.onDestroy()
    }
}

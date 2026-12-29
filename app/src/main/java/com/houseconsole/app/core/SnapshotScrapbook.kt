package com.houseconsole.app.core

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.houseconsole.app.MainActivity
import com.houseconsole.app.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import androidx.core.net.toUri

/**
 * Local rolling JPEG scrapbook for doorbell chimes and front-door motion events (max 24 entries),
 * so "While You Were Out" and Camera Events can show actual photos instead of text-only timestamps.
 */
@Serializable
data class ScrapbookEntry(
    val id: String,
    val cameraId: String,
    val cameraName: String,
    val label: String,
    val timestampMs: Long,
    val fileName: String,
)

class SnapshotScrapbook(context: Context) {
    private val dir = File(context.filesDir, "snapshots").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")
    private val json = Json { ignoreUnknownKeys = true }

    fun list(): List<ScrapbookEntry> = runCatching {
        if (!indexFile.exists()) return emptyList()
        json.decodeFromString<List<ScrapbookEntry>>(indexFile.readText())
            .filter { File(dir, it.fileName).exists() }
            .sortedByDescending { it.timestampMs }
    }.getOrDefault(emptyList())

    fun fileOf(entry: ScrapbookEntry): File = File(dir, entry.fileName)

    fun save(cameraId: String, cameraName: String, label: String, jpegBytes: ByteArray): ScrapbookEntry? {
        if (jpegBytes.size < 256) return null
        val now = System.currentTimeMillis()
        val id = "snap_$now"
        val fileName = "$id.jpg"
        return runCatching {
            File(dir, fileName).writeBytes(jpegBytes)
            val entry = ScrapbookEntry(id, cameraId, cameraName, label, now, fileName)
            val all = (listOf(entry) + list()).take(MAX_ENTRIES)
            val keep = all.map { it.fileName }.toSet()
            dir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".jpg") && f.name !in keep) f.delete()
            }
            indexFile.writeText(json.encodeToString(all))
            entry
        }.getOrNull()
    }

    fun updateLabel(entryId: String, newLabel: String) {
        val clean = newLabel.trim()
        if (clean.isEmpty()) return
        runCatching {
            val updated = list().map { if (it.id == entryId) it.copy(label = clean) else it }
            indexFile.writeText(json.encodeToString(updated))
        }
    }

    companion object {
        private const val MAX_ENTRIES = 24
    }
}

/**
 * Posts quiet, glanceable Android ongoing notifications for active appliance cycles, AC auto-off
 * timers, and One-Off Promises (auto-clearing when done), plus one-shot promise/arrival alerts.
 */
object LiveProgressNotifier {
    private const val CHANNEL_LIVE = "house_live_progress"
    private const val CHANNEL_ALERTS = "house_assistant_alerts"
    private const val CHANNEL_FAMILY_MESSAGES = "house_family_messages"
    private const val ID_LIVE = 4101
    private const val ID_ALERT_BASE = 4200
    private const val ID_MSG_BASE = 4300

    private fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return false
            }
        }
        return true
    }

    private fun ensureChannels(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL_LIVE) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_LIVE, "Active Home Timers & Cycles", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Glanceable progress for active appliance cycles, AC timers, and scheduled promises"
                    setShowBadge(false)
                },
            )
        }
        if (mgr.getNotificationChannel(CHANNEL_ALERTS) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERTS, "House Assistant Alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "One-off promise completions and arrival notes"
                },
            )
        }
        if (mgr.getNotificationChannel(CHANNEL_FAMILY_MESSAGES) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_FAMILY_MESSAGES, "Family Messages", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Direct and group messages from family members in House Control"
                },
            )
        }
    }

    fun updateLiveStatus(
        context: Context,
        title: String?,
        subtitle: String?,
        progressPct: Int? = null,
        deepLinkRoute: String? = null,
    ) {
        if (!canNotify(context)) return
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        if (title.isNullOrBlank()) {
            mgr.cancel(ID_LIVE)
            return
        }
        ensureChannels(context)
        val launchIntent = if (!deepLinkRoute.isNullOrBlank()) {
            Intent(
                Intent.ACTION_VIEW,
                "${com.houseconsole.app.BuildConfig.AUTH_SCHEME}://console/$deepLinkRoute".toUri(),
                context,
                MainActivity::class.java,
            ).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP }
        } else {
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP }
        }
        val pi = PendingIntent.getActivity(
            context,
            ID_LIVE,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_LIVE)
            .setSmallIcon(R.drawable.ic_brand_mark)
            .setContentTitle(title)
            .setContentText(subtitle.orEmpty())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(pi)
        if (progressPct != null) {
            builder.setProgress(100, progressPct.coerceIn(0, 100), false)
        }
        mgr.notify(ID_LIVE, builder.build())
    }

    fun postAlert(context: Context, title: String, body: String) {
        if (!canNotify(context)) return
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannels(context)
        val pi = PendingIntent.getActivity(
            context,
            ID_ALERT_BASE,
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_brand_mark)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        mgr.notify(ID_ALERT_BASE + ((System.currentTimeMillis() / 1000L) % 50).toInt(), n)
    }

    fun postFamilyMessage(context: Context, senderName: String, body: String, threadTag: String = "") {
        if (!canNotify(context)) return
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannels(context)
        val pi = PendingIntent.getActivity(
            context,
            ID_MSG_BASE + (threadTag.hashCode() and 0x3F),
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_FAMILY_MESSAGES)
            .setSmallIcon(R.drawable.ic_brand_mark)
            .setContentTitle(senderName)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        mgr.notify(ID_MSG_BASE + ((System.currentTimeMillis() / 1000L) % 60).toInt(), n)
    }
}

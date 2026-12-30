package com.houseconsole.app.doorbell

import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.edit
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/**
 * Opt-in monotonic latency tracer for incoming doorbell & alert calls (#5).
 * Records receive -> notify -> open -> screen -> load hops plus safe Doze/standby diagnostics,
 * anchored onto Home Assistant's clock with an NTP-style midpoint round trip.
 */
object AlertCallLatencyTracer {
    private const val PREFS_NAME = "alert_call_prefs"
    private const val KEY_DEVICE_ID = "alert_device_id"
    private const val KEY_RECENT_TRACES = "recent_latency_traces"
    private const val KEY_AUDIO_DEFAULT = "default_audio_output"
    private const val MAX_LOCAL_TRACES = 10

    private val json = Json { ignoreUnknownKeys = true }
    private val activeMarks = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()

    data class DeviceDiagnosticSnapshot(
        val idle: Boolean,
        val interactive: Boolean,
        val powerSave: Boolean,
        val standbyBucket: String,
        val fullScreenIntent: Boolean,
        val network: String,
    )

    data class LocalTraceEntry(
        val callId: String,
        val totalMs: Long?,
        val deliveryMs: Long?,
        val phoneMs: Long?,
        val openMs: Long?,
        val loadMs: Long?,
        val syncErrorMs: Long,
        val fullScreenIntent: Boolean,
        val recordedAtMs: Long,
    )

    fun deviceId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.length >= 12 }
        if (existing != null) return existing
        val created = "dev_${java.util.UUID.randomUUID().toString().replace("-", "").take(20)}"
        prefs.edit { putString(KEY_DEVICE_ID, created) }
        return created
    }

    fun defaultAudioOutput(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_AUDIO_DEFAULT, "speaker")
            .takeIf { it == "earpiece" } ?: "speaker"

    fun setDefaultAudioOutput(context: Context, route: String) {
        val safe = if (route == "earpiece") "earpiece" else "speaker"
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putString(KEY_AUDIO_DEFAULT, safe) }
    }

    fun mark(callId: String, step: String, elapsedMs: Long = SystemClock.elapsedRealtime()) {
        val id = callId.trim()
        if (id.isEmpty()) return
        val bucket = activeMarks.getOrPut(id) { ConcurrentHashMap() }
        bucket.putIfAbsent(step, elapsedMs)
    }

    fun marksFor(callId: String): Map<String, Long> =
        activeMarks[callId.trim()]?.toMap().orEmpty()

    fun clearMarks(callId: String) {
        activeMarks.remove(callId.trim())
    }

    fun captureDeviceDiagnostics(context: Context): DeviceDiagnosticSnapshot {
        val pm = context.getSystemService(PowerManager::class.java)
        val idle = pm?.isDeviceIdleMode == true
        val interactive = pm?.isInteractive == true
        val powerSave = pm?.isPowerSaveMode == true
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val standby = when (usm?.appStandbyBucket) {
            UsageStatsManager.STANDBY_BUCKET_ACTIVE -> "active"
            UsageStatsManager.STANDBY_BUCKET_WORKING_SET -> "working_set"
            UsageStatsManager.STANDBY_BUCKET_FREQUENT -> "frequent"
            UsageStatsManager.STANDBY_BUCKET_RARE -> "rare"
            UsageStatsManager.STANDBY_BUCKET_RESTRICTED -> "restricted"
            else -> "unknown"
        }
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.activeNetwork?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
        val network = when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            else -> "other"
        }
        return DeviceDiagnosticSnapshot(
            idle = idle,
            interactive = interactive,
            powerSave = powerSave,
            standbyBucket = standby,
            fullScreenIntent = DoorbellCallNotifier.canUseFullScreenIntent(context),
            network = network,
        )
    }

    fun listLocalTraces(context: Context): List<LocalTraceEntry> {
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RECENT_TRACES, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                LocalTraceEntry(
                    callId = (o["call_id"] as? JsonPrimitive)?.content.orEmpty(),
                    totalMs = (o["total_ms"] as? JsonPrimitive)?.longOrNull,
                    deliveryMs = (o["delivery_ms"] as? JsonPrimitive)?.longOrNull,
                    phoneMs = (o["phone_ms"] as? JsonPrimitive)?.longOrNull,
                    openMs = (o["open_ms"] as? JsonPrimitive)?.longOrNull,
                    loadMs = (o["load_ms"] as? JsonPrimitive)?.longOrNull,
                    syncErrorMs = (o["sync_error_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
                    fullScreenIntent = (o["fsi"] as? JsonPrimitive)?.content == "true",
                    recordedAtMs = (o["at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveLocalTrace(context: Context, entry: LocalTraceEntry) {
        val next = (listOf(entry) + listLocalTraces(context).filterNot { it.callId == entry.callId })
            .take(MAX_LOCAL_TRACES)
        val arr = JsonArray(
            next.map { e ->
                buildJsonObject {
                    put("call_id", e.callId)
                    e.totalMs?.let { put("total_ms", it) }
                    e.deliveryMs?.let { put("delivery_ms", it) }
                    e.phoneMs?.let { put("phone_ms", it) }
                    e.openMs?.let { put("open_ms", it) }
                    e.loadMs?.let { put("load_ms", it) }
                    put("sync_error_ms", e.syncErrorMs)
                    put("fsi", e.fullScreenIntent)
                    put("at_ms", e.recordedAtMs)
                }
            },
        )
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putString(KEY_RECENT_TRACES, arr.toString()) }
    }

    suspend fun submitReportIfTraced(context: Context, ha: HaSocket, callId: String) {
        val marks = marksFor(callId)
        if (marks.isEmpty()) return
        val diag = captureDeviceDiagnostics(context)
        val sentMono = SystemClock.elapsedRealtime()
        val timeRes = runCatching { ha.call("house_control/time", JsonObject(emptyMap())) }.getOrNull()
        val recvMono = SystemClock.elapsedRealtime()
        val serverNow = ((timeRes as? JsonObject)?.get("now") as? JsonPrimitive)?.longOrNull ?: return
        val sync = CoreAlertCallsAndPairing.AlertLatencyMath.computeClockOffset(sentMono, recvMono, serverNow)
        val report = buildJsonObject {
            put(
                "marks",
                buildJsonObject {
                    marks.forEach { (k, v) -> put(k, v) }
                },
            )
            put(
                "sync",
                buildJsonObject {
                    put("sent", sentMono)
                    put("received", recvMono)
                    put("server_time", serverNow)
                },
            )
            put(
                "device",
                buildJsonObject {
                    put("idle", diag.idle)
                    put("interactive", diag.interactive)
                    put("power_save", diag.powerSave)
                    put("standby_bucket", diag.standbyBucket)
                    put("full_screen_intent", diag.fullScreenIntent)
                    put("network", diag.network)
                },
            )
        }
        val did = deviceId(context)
        val submitRes = runCatching {
            ha.call(
                "house_control/alert_report_timing",
                buildJsonObject {
                    put("call_id", callId)
                    put("device_id", did)
                    put("report", report)
                },
            )
        }.getOrNull()
        val summaryObj = (submitRes as? JsonObject)?.get("summary") as? JsonObject
        saveLocalTrace(
            context,
            LocalTraceEntry(
                callId = callId,
                totalMs = (summaryObj?.get("total_ms") as? JsonPrimitive)?.longOrNull,
                deliveryMs = (summaryObj?.get("delivery_ms") as? JsonPrimitive)?.longOrNull,
                phoneMs = (summaryObj?.get("phone_ms") as? JsonPrimitive)?.longOrNull,
                openMs = (summaryObj?.get("open_ms") as? JsonPrimitive)?.longOrNull,
                loadMs = (summaryObj?.get("load_ms") as? JsonPrimitive)?.longOrNull,
                syncErrorMs = Math.round(sync.syncErrorMs),
                fullScreenIntent = diag.fullScreenIntent,
                recordedAtMs = System.currentTimeMillis(),
            ),
        )
        clearMarks(callId)
    }
}

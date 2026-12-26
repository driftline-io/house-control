package com.houseconsole.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI
import java.time.ZonedDateTime
import java.util.Locale

/* -------------------------------------------------------------------------- */
/* #2 SYNCHRONIZED TABLET AUDIO ENDPOINT PLANNER                              */
/* -------------------------------------------------------------------------- */

object AudioSyncPlanner {
    const val DEFAULT_MAX_SYNC_DELAY_MS = 5_000L

    /** Computes how long this tablet should wait before starting playback to align with sibling rooms. */
    fun computeStartDelayMs(
        targetStartEpochMs: Long?,
        nowEpochMs: Long,
        clockOffsetMs: Long = 0L,
        maxDelayMs: Long = DEFAULT_MAX_SYNC_DELAY_MS,
    ): Long {
        if (targetStartEpochMs == null || targetStartEpochMs <= 0L) return 0L
        val adjustedNow = nowEpochMs + clockOffsetMs
        return (targetStartEpochMs - adjustedNow).coerceIn(0L, maxDelayMs)
    }

    /**
     * Allows HTTPS stream URLs or plaintext HTTP strictly to RFC1918/loopback/link-local LAN hosts.
     * Blocks `file://`, `content://`, embedded credentials, and plaintext public hosts.
     */
    fun isAllowedAudioStreamUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        if (uri.userInfo != null) return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return when (scheme) {
            "https" -> host.isNotBlank()
            "http" -> LanPeerCallProtocol.isAllowedLanAddress(host)
            else -> false
        }
    }
}

/**
 * Clean-room NTP-style clock-drift estimator with median smoothing & outlier rejection,
 * replacing static `clockOffsetMs = 0L` across sibling room tablets.
 */
class ClockDriftFilter(private val windowSize: Int = 7, private val maxRttMs: Long = 250L) {
    private val samples = ArrayDeque<Long>()

    @Synchronized
    fun recordExchange(t0LocalSend: Long, t1RemoteRecv: Long, t2RemoteSend: Long, t3LocalRecv: Long): Long {
        val rtt = (t3LocalRecv - t0LocalSend) - (t2RemoteSend - t1RemoteRecv)
        if (rtt in 0L..maxRttMs) {
            val offset = ((t1RemoteRecv - t0LocalSend) + (t2RemoteSend - t3LocalRecv)) / 2L
            samples.addLast(offset)
            while (samples.size > windowSize) samples.removeFirst()
        }
        return currentOffsetMs()
    }

    @Synchronized
    fun currentOffsetMs(): Long {
        if (samples.isEmpty()) return 0L
        val sorted = samples.sorted()
        return sorted[sorted.size / 2]
    }

    @Synchronized
    fun reset() = samples.clear()
}

/** Reference-counted local audio ducking state machine for voice prompts & doorbell announcements. */
class VoiceDuckController(private val duckFactor: Float = 0.25f) {
    private var activeHolders = 0
    private var savedVolume: Float? = null

    @Synchronized
    fun acquireDuck(currentVolume: Float): Float {
        if (activeHolders == 0) savedVolume = currentVolume.coerceIn(0f, 1f)
        activeHolders++
        return (savedVolume ?: currentVolume) * duckFactor.coerceIn(0.05f, 0.8f)
    }

    @Synchronized
    fun releaseDuck(currentVolume: Float): Float {
        if (activeHolders <= 0) return currentVolume
        activeHolders--
        if (activeHolders == 0) {
            val restore = savedVolume ?: currentVolume
            savedVolume = null
            return restore
        }
        return currentVolume
    }

    @Synchronized
    fun isDucked(): Boolean = activeHolders > 0
}

/* -------------------------------------------------------------------------- */
/* #3 DEVICE-LOCAL OFFLINE ALARM SCHEDULING MATH                              */
/* -------------------------------------------------------------------------- */

object OfflineAlarmMath {
    fun fireKey(now: ZonedDateTime): String =
        "${now.toLocalDate()}T%02d:%02d".format(Locale.US, now.hour, now.minute)

    /** Returns the next trigger epoch ms for an enabled [LocalAlarm] (DST-safe in [now]'s zone). */
    fun nextTriggerMs(alarm: LocalAlarm, now: ZonedDateTime): Long? {
        if (!alarm.enabled) return null
        val nowMs = now.toInstant().toEpochMilli()
        if (alarm.snoozedUntilMs > nowMs) return alarm.snoozedUntilMs

        for (dayOffset in 0..7) {
            val candDate = now.toLocalDate().plusDays(dayOffset.toLong())
            val dow = candDate.dayOfWeek.value // 1=Mon..7=Sun
            if (alarm.weekdays.isNotEmpty() && dow !in alarm.weekdays) continue
            val candZdt = candDate
                .atTime(alarm.hour.coerceIn(0, 23), alarm.minute.coerceIn(0, 59))
                .atZone(now.zone)
            val candMs = candZdt.toInstant().toEpochMilli()
            if (candMs > nowMs - 1_000L && fireKey(candZdt) != alarm.lastFiredKey) {
                return candMs
            }
        }
        return null
    }

    /** Finds the earliest upcoming enabled alarm across all saved alarms. */
    fun nextScheduledAlarm(alarms: List<LocalAlarm>, now: ZonedDateTime): Pair<LocalAlarm, Long>? {
        var best: Pair<LocalAlarm, Long>? = null
        for (alarm in alarms) {
            val ts = nextTriggerMs(alarm, now) ?: continue
            if (best == null || ts < best.second) {
                best = alarm to ts
            }
        }
        return best
    }
}

/* -------------------------------------------------------------------------- */
/* #4 LAN PEER AUTO-DISCOVERY & DIRECT KIOSK CALL PROTOCOL                    */
/* -------------------------------------------------------------------------- */

object LanPeerCallProtocol {
    const val NSD_SERVICE_TYPE = "_houseconsole._tcp."
    const val DEFAULT_PEER_PORT = 7426
    const val MAX_FRAME_BYTES = 256 * 1024

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    data class LanPeer(
        val deviceId: String,
        val displayName: String,
        val roomName: String = "",
        val host: String,
        val port: Int = DEFAULT_PEER_PORT,
        val videoCapable: Boolean = false,
        val lastSeenMs: Long = 0L,
    )

    @Serializable
    enum class SignalType {
        INVITE, ACCEPT, DECLINE, BUSY, HANGUP
    }

    @Serializable
    data class CallSignal(
        val callId: String,
        val type: SignalType,
        val fromDeviceId: String,
        val fromName: String,
        val fromRoom: String = "",
        val videoRequested: Boolean = false,
        val timestampMs: Long = 0L,
    )

    fun encodeSignal(signal: CallSignal): String = json.encodeToString(signal)

    fun decodeSignal(raw: String): CallSignal? = runCatching {
        val sig = json.decodeFromString<CallSignal>(raw)
        if (sig.callId.isBlank() || sig.fromDeviceId.isBlank()) null else sig
    }.getOrNull()

    /** Strictly allows loopback, RFC1918 site-local, or link-local IP addresses (rejects public IPs & CGNAT). */
    fun isAllowedLanAddress(rawHost: String): Boolean {
        val cleaned = rawHost.trim().removePrefix("[").removeSuffix("]").substringBefore('%')
        if (cleaned.isEmpty() || cleaned == "0.0.0.0" || cleaned == "::") return false
        if (cleaned.equals("localhost", ignoreCase = true)) return true
        // Only resolve numeric literals (never trigger arbitrary DNS lookups during validation).
        val isIpLiteral = cleaned.all { it.isDigit() || it == '.' } || ':' in cleaned
        if (!isIpLiteral) return false
        val addr = runCatching { InetAddress.getByName(cleaned) }.getOrNull() ?: return false
        if (addr is Inet4Address) {
            val b = addr.address
            val o1 = b[0].toInt() and 0xFF
            val o2 = b[1].toInt() and 0xFF
            // Reject 100.64.0.0/10 carrier-grade NAT; allow loopback, 10/8, 172.16/12, 192.168/16, 169.254/16.
            if (o1 == 100 && o2 in 64..127) return false
        }
        return addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.isEmpty() || a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }
}

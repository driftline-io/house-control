package com.houseconsole.app.ha

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.core.content.ContextCompat
import com.houseconsole.app.core.Endpoints
import com.houseconsole.core.ha.CoreWledAndAudioDsp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class DiscoveredWledController(
    val name: String,
    val ipv4: String,
    val reachability: CoreWledAndAudioDsp.WledReachability = CoreWledAndAudioDsp.WledReachability.ONLINE_ON,
    val ledCount: Int = 60,
    val maxFps: Int = 42,
)

/**
 * Bounded LAN `_wled._tcp.` mDNS discovery, tri-state HTTP `/json/state` probe,
 * and opt-in session-only Music-Reactive DDP (`:4048`) streamer.
 */
class WledControllerCoordinator(context: Context) {
    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val _discovered = MutableStateFlow<List<DiscoveredWledController>>(emptyList())
    val discovered: StateFlow<List<DiscoveredWledController>> = _discovered.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _musicSyncTargetIp = MutableStateFlow<String?>(null)
    val musicSyncTargetIp: StateFlow<String?> = _musicSyncTargetIp.asStateFlow()

    private val _lastDspFrame = MutableStateFlow<CoreWledAndAudioDsp.DspFrame?>(null)
    val lastDspFrame: StateFlow<CoreWledAndAudioDsp.DspFrame?> = _lastDspFrame.asStateFlow()

    @Volatile private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val resolveLock = Any()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var musicSyncJob: Job? = null

    @Synchronized
    fun startDiscovery() {
        val mgr = nsd ?: return
        if (discoveryListener != null) return
        if (!Endpoints.isOnLocalNetworkTransport(appContext) || !Endpoints.hasLocalNetworkPermission(appContext)) return
        val dl = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { stopDiscovery() }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) { discoveryListener = null; _scanning.value = false }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val nm = serviceInfo.serviceName ?: return
                _discovered.update { list -> list.filterNot { it.name == nm } }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (_discovered.value.size >= CoreWledAndAudioDsp.MAX_WLED_DISCOVERED_DEVICES) return
                if (!serviceInfo.serviceType.contains("_wled", ignoreCase = true)) return
                val next = synchronized(resolveLock) {
                    if (resolving) { if (resolveQueue.size < 64) resolveQueue.addLast(serviceInfo); return }
                    resolving = true; serviceInfo
                }
                resolveWled(mgr, next)
            }
        }
        discoveryListener = dl
        _scanning.value = true
        runCatching { mgr.discoverServices("_wled._tcp.", NsdManager.PROTOCOL_DNS_SD, dl) }
            .onFailure { discoveryListener = null; _scanning.value = false }
    }

    private fun finishWledResolve(mgr: NsdManager) {
        val next = synchronized(resolveLock) {
            val item = resolveQueue.removeFirstOrNull()
            if (item == null) resolving = false
            item
        }
        if (next != null) resolveWled(mgr, next)
    }

    @Suppress("DEPRECATION")
    private fun resolveWled(mgr: NsdManager, info: NsdServiceInfo) {
        val ok = runCatching {
            mgr.resolveService(
                info,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { finishWledResolve(mgr) }
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val ip = if (Build.VERSION.SDK_INT >= 34) {
                            resolved.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                        } else {
                            resolved.host?.hostAddress
                        }?.trim().orEmpty()
                        if (CoreWledAndAudioDsp.isStrictPrivateIpv4(ip)) {
                            val name = resolved.serviceName?.trim()?.ifBlank { "WLED ($ip)" } ?: "WLED ($ip)"
                            _discovered.update { prev ->
                                val filtered = prev.filterNot { it.ipv4 == ip }
                                if (filtered.size >= CoreWledAndAudioDsp.MAX_WLED_DISCOVERED_DEVICES) prev
                                else (filtered + DiscoveredWledController(name, ip)).sortedBy { it.name.lowercase() }
                            }
                        }
                        finishWledResolve(mgr)
                    }
                },
            )
        }.isSuccess
        if (!ok) finishWledResolve(mgr)
    }

    @Synchronized
    fun stopDiscovery() {
        val mgr = nsd ?: return
        val dl = discoveryListener ?: run { _scanning.value = false; return }
        discoveryListener = null
        _scanning.value = false
        synchronized(resolveLock) { resolveQueue.clear(); resolving = false }
        runCatching { mgr.stopServiceDiscovery(dl) }
    }

    suspend fun probeController(ipv4: String): DiscoveredWledController? = withContext(Dispatchers.IO) {
        if (!CoreWledAndAudioDsp.isStrictPrivateIpv4(ipv4)) return@withContext null
        runCatching {
            val req = Request.Builder().url("http://$ipv4/json").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use DiscoveredWledController("WLED ($ipv4)", ipv4, CoreWledAndAudioDsp.WledReachability.OFFLINE_UNREACHABLE)
                val src = resp.body.source()
                src.request(65_536L)
                val body = src.buffer.clone().readUtf8(minOf(src.buffer.size, 65_536L))
                val obj = json.parseToJsonElement(body) as? JsonObject ?: return@use null
                val stateObj = obj["state"] as? JsonObject
                val infoObj = obj["info"] as? JsonObject
                val ledsObj = infoObj?.get("leds") as? JsonObject
                val on = (stateObj?.get("on") as? JsonPrimitive)?.booleanOrNull
                val count = (ledsObj?.get("count") as? JsonPrimitive)?.intOrNull?.coerceIn(1, 2048) ?: 60
                val fps = (ledsObj?.get("fps") as? JsonPrimitive)?.intOrNull?.coerceIn(10, 60) ?: 42
                val nm = (infoObj?.get("name") as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: "WLED ($ipv4)"
                DiscoveredWledController(
                    name = nm,
                    ipv4 = ipv4,
                    reachability = CoreWledAndAudioDsp.resolveWledReachability(on, true),
                    ledCount = count,
                    maxFps = fps,
                )
            }
        }.getOrElse {
            DiscoveredWledController("WLED ($ipv4)", ipv4, CoreWledAndAudioDsp.WledReachability.OFFLINE_UNREACHABLE)
        }
    }

    /** Sends an explicit HA Identify flash OR a brief WLED DDP corner/strip confirmation pulse. */
    suspend fun identifyWledOrLight(
        ha: HaSocket,
        lightEntityId: String?,
        wledIpv4: String? = null,
        ledCount: Int = 60,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!lightEntityId.isNullOrBlank()) {
            runCatching {
                ha.callService(
                    "light",
                    "turn_on",
                    lightEntityId,
                    kotlinx.serialization.json.buildJsonObject {
                        put("flash", JsonPrimitive("short"))
                    },
                )
                return@withContext true
            }
        }
        val ip = wledIpv4?.takeIf { CoreWledAndAudioDsp.isStrictPrivateIpv4(it) } ?: return@withContext false
        runCatching {
            val rgb = ByteArray(ledCount.coerceIn(12, 300) * 3)
            for (i in 0 until (rgb.size / 3)) {
                val quarter = (i * 4) / (rgb.size / 3)
                when (quarter) {
                    0 -> { rgb[i * 3] = 240.toByte(); rgb[i * 3 + 1] = 70; rgb[i * 3 + 2] = 60 }
                    1 -> { rgb[i * 3] = 60; rgb[i * 3 + 1] = 220.toByte(); rgb[i * 3 + 2] = 90 }
                    2 -> { rgb[i * 3] = 60; rgb[i * 3 + 1] = 140.toByte(); rgb[i * 3 + 2] = 250.toByte() }
                    else -> { rgb[i * 3] = 250.toByte(); rgb[i * 3 + 1] = 210.toByte(); rgb[i * 3 + 2] = 70 }
                }
            }
            val pkt = CoreWledAndAudioDsp.buildDdpPacket(rgb)
            DatagramSocket().use { sock ->
                sock.send(DatagramPacket(pkt, pkt.size, InetAddress.getByName(ip), CoreWledAndAudioDsp.DDP_PORT))
            }
            delay(1200L)
            true
        }.getOrDefault(false)
    }

    /** Opt-in session-only audio-reactive DDP stream (stops automatically when disabled or confirmed WLED off). */
    @SuppressLint("MissingPermission")
    fun toggleMusicSyncSession(scope: CoroutineScope, ipv4: String, ledCount: Int = 60) {
        if (_musicSyncTargetIp.value == ipv4) {
            stopMusicSync()
            return
        }
        stopMusicSync()
        if (!CoreWledAndAudioDsp.isStrictPrivateIpv4(ipv4)) return
        val hasMic = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) return
        _musicSyncTargetIp.value = ipv4
        musicSyncJob = scope.launch(Dispatchers.IO) {
            val rate = 48000
            val frameSamples = 480
            val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                .coerceAtLeast(frameSamples * 4)
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT, minBuf)
            }.getOrNull()
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { rec?.release() }
                if (_musicSyncTargetIp.value == ipv4) _musicSyncTargetIp.value = null
                return@launch
            }
            val dsp = CoreWledAndAudioDsp.MusicReactiveAudioDsp(rate, frameSamples)
            val pcm = ShortArray(frameSamples * 2)
            val count = ledCount.coerceIn(12, 300)
            val rgb = ByteArray(count * 3)
            val addr = InetAddress.getByName(ipv4)
            var lastProbeMs = 0L
            try {
                rec.startRecording()
                DatagramSocket().use { sock ->
                    while (isActive && _musicSyncTargetIp.value == ipv4) {
                        val read = rec.read(pcm, 0, pcm.size)
                        if (read < pcm.size) continue
                        val frame = dsp.analyzeStereo(pcm)
                        _lastDspFrame.value = frame
                        val now = System.currentTimeMillis()
                        if (now - lastProbeMs >= 4000L) {
                            lastProbeMs = now
                            val probed = probeController(ipv4)
                            if (probed?.reachability == CoreWledAndAudioDsp.WledReachability.ONLINE_OFF) break
                        }
                        val bassC = (frame.bass * 255.0).roundToInt().coerceIn(0, 255)
                        val midC = (frame.mid * 255.0).roundToInt().coerceIn(0, 255)
                        val trebC = (frame.treble * 255.0).roundToInt().coerceIn(0, 255)
                        val warmFloor = (frame.ambient * 48.0).roundToInt().coerceIn(4, 52)
                        for (i in 0 until count) {
                            val norm = i.toDouble() / count.coerceAtLeast(1)
                            val (r, g, b) = when {
                                norm < 0.34 -> Triple(maxOf(bassC, warmFloor), (midC * 0.4).roundToInt(), (warmFloor * 0.4).roundToInt())
                                norm < 0.68 -> Triple(maxOf((bassC * 0.4).roundToInt(), warmFloor), midC, (trebC * 0.5).roundToInt())
                                else -> Triple((warmFloor * 0.6).roundToInt(), (midC * 0.5).roundToInt(), maxOf(trebC, warmFloor))
                            }
                            rgb[i * 3] = r.toByte()
                            rgb[i * 3 + 1] = g.toByte()
                            rgb[i * 3 + 2] = b.toByte()
                        }
                        val pkt = CoreWledAndAudioDsp.buildDdpPacket(rgb)
                        sock.send(DatagramPacket(pkt, pkt.size, addr, CoreWledAndAudioDsp.DDP_PORT))
                    }
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { rec.stop() }
                runCatching { rec.release() }
                if (_musicSyncTargetIp.value == ipv4) {
                    _musicSyncTargetIp.value = null
                    _lastDspFrame.value = null
                }
            }
        }
    }

    fun stopMusicSync() {
        musicSyncJob?.cancel()
        musicSyncJob = null
        _musicSyncTargetIp.value = null
        _lastDspFrame.value = null
    }
}

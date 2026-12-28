package com.houseconsole.app.kiosk

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Dual-probe internet reachability monitor with 2-failure / 2-success hysteresis.
 * Lets the wall panel clearly separate "HA Local OK · Internet Offline" from "HA Offline".
 */
class WanConnectivityMonitor(
    baseClient: OkHttpClient,
    private val probeUrls: List<String> = CoreVoiceAndProviderPolicy.DEFAULT_PROBE_URLS,
) {
    private val probeClient = baseClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    @Volatile
    var snapshot: CoreVoiceAndProviderPolicy.WanSnapshot = CoreVoiceAndProviderPolicy.WanSnapshot()
        private set

    suspend fun probeOnce(nowMs: Long = System.currentTimeMillis()): CoreVoiceAndProviderPolicy.WanSnapshot {
        val results = withContext(Dispatchers.IO) {
            coroutineScope {
                probeUrls.map { url ->
                    async { probeSingleEndpoint(url) }
                }.awaitAll()
            }
        }
        val next = CoreVoiceAndProviderPolicy.evaluateWanProbe(snapshot, results, nowMs)
        snapshot = next
        return next
    }

    private fun probeSingleEndpoint(url: String): Boolean = runCatching {
        val req = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", "HouseControl-WanProbe/1.0")
            .build()
        probeClient.newCall(req).execute().use { resp ->
            resp.code in 200..399
        }
    }.getOrDefault(false)

    companion object {
        @Composable
        internal fun rememberSnapshot(
            httpClient: OkHttpClient,
            enabled: Boolean,
        ): CoreVoiceAndProviderPolicy.WanSnapshot {
            val monitor = remember(httpClient) { WanConnectivityMonitor(httpClient) }
            var snap by remember { mutableStateOf(CoreVoiceAndProviderPolicy.WanSnapshot()) }
            LaunchedEffect(enabled, monitor) {
                if (!enabled) {
                    snap = CoreVoiceAndProviderPolicy.WanSnapshot()
                    return@LaunchedEffect
                }
                while (true) {
                    snap = monitor.probeOnce()
                    val interval = if (snap.state == CoreVoiceAndProviderPolicy.WanState.OFFLINE) 15_000L else 45_000L
                    delay(interval)
                }
            }
            return snap
        }
    }
}

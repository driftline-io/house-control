package com.houseconsole.app.kiosk

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.houseconsole.app.core.Endpoints
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Dual-probe internet reachability monitor with 2-failure / 1-success hysteresis.
 * Lets the wall panel clearly separate "HA Local OK · Internet Offline" from "HA Offline".
 */
class WanConnectivityMonitor(
    baseClient: OkHttpClient,
    private val probeUrls: List<String> = CoreVoiceAndProviderPolicy.DEFAULT_PROBE_URLS,
    private val osValidatedProvider: () -> Boolean = { false },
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

    suspend fun probeOnce(
        nowMs: Long = System.currentTimeMillis(),
        osNetworkValidated: Boolean = osValidatedProvider(),
    ): CoreVoiceAndProviderPolicy.WanSnapshot {
        val results = withContext(Dispatchers.IO) {
            coroutineScope {
                probeUrls.map { url ->
                    async { probeSingleEndpoint(url) }
                }.awaitAll()
            }
        }
        val next = CoreVoiceAndProviderPolicy.evaluateWanProbe(
            prev = snapshot,
            probeResults = results,
            nowMs = nowMs,
            osNetworkValidated = osNetworkValidated,
        )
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
        internal fun isOsNetworkValidated(context: Context): Boolean = runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrDefault(false)

        @Composable
        internal fun rememberSnapshot(
            httpClient: OkHttpClient,
            enabled: Boolean,
            haOnline: Boolean = false,
            haActiveBaseUrlFlow: StateFlow<String>? = null,
        ): CoreVoiceAndProviderPolicy.WanSnapshot {
            val appContext = LocalContext.current.applicationContext
            val lifecycleOwner = LocalLifecycleOwner.current
            var isStarted by remember(lifecycleOwner) {
                mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            }
            DisposableEffect(lifecycleOwner) {
                val obs = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> isStarted = true
                        Lifecycle.Event.ON_STOP -> isStarted = false
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(obs)
                onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
            }
            val haActiveBaseUrl = haActiveBaseUrlFlow?.collectAsStateWithLifecycle()?.value.orEmpty()
            val haConnectedLocally = CoreVoiceAndProviderPolicy.isHaConnectedLocally(
                activeBaseUrl = haActiveBaseUrl,
                isLocalUrl = Endpoints::isLocalAddress,
                isOnLocalTransport = Endpoints.isOnLocalNetworkTransport(appContext),
            )
            val suppressProbes = haOnline && !haConnectedLocally
            var networkEpoch by remember { mutableIntStateOf(0) }
            DisposableEffect(appContext, enabled, isStarted, suppressProbes) {
                if (!enabled || !isStarted || suppressProbes) return@DisposableEffect onDispose {}
                val cm = appContext.getSystemService(ConnectivityManager::class.java)
                    ?: return@DisposableEffect onDispose {}
                val mainHandler = Handler(Looper.getMainLooper())
                var lastValidated: Boolean? = runCatching { isOsNetworkValidated(appContext) }.getOrNull()
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        mainHandler.post { networkEpoch += 1 }
                    }
                    override fun onLost(network: Network) {
                        mainHandler.post { networkEpoch += 1 }
                    }
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        if (lastValidated != validated) {
                            lastValidated = validated
                            mainHandler.post { networkEpoch += 1 }
                        }
                    }
                }
                runCatching { cm.registerDefaultNetworkCallback(cb) }
                onDispose { runCatching { cm.unregisterNetworkCallback(cb) } }
            }
            val monitor = remember(httpClient, appContext) {
                WanConnectivityMonitor(httpClient, osValidatedProvider = { isOsNetworkValidated(appContext) })
            }
            var snap by remember { mutableStateOf(CoreVoiceAndProviderPolicy.WanSnapshot()) }
            LaunchedEffect(enabled, monitor, suppressProbes, isStarted, networkEpoch) {
                if (!enabled) {
                    snap = CoreVoiceAndProviderPolicy.WanSnapshot()
                    return@LaunchedEffect
                }
                if (suppressProbes) {
                    snap = CoreVoiceAndProviderPolicy.WanSnapshot(
                        state = CoreVoiceAndProviderPolicy.WanState.ONLINE,
                        checkedAtMs = System.currentTimeMillis(),
                    )
                    return@LaunchedEffect
                }
                if (!isStarted) return@LaunchedEffect
                while (true) {
                    snap = monitor.probeOnce()
                    val interval = if (snap.state == CoreVoiceAndProviderPolicy.WanState.OFFLINE) 15_000L else 45_000L
                    delay(interval)
                }
            }
            val effectiveState = CoreVoiceAndProviderPolicy.reconcileWanState(
                probedState = snap.state,
                haOnline = haOnline,
                haConnectedLocally = haConnectedLocally,
                osNetworkValidated = isOsNetworkValidated(appContext),
            )
            return if (effectiveState == snap.state) snap else snap.copy(state = effectiveState)
        }
    }
}

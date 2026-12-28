package com.houseconsole.core.ha

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest

/**
 * Runs [block] returning a [Result], rethrowing [CancellationException] so cooperative structured
 * concurrency is never swallowed on timeout or job cancellation.
 */
inline fun <R> suspendRunCatching(block: () -> R): Result<R> = try {
    Result.success(block())
} catch (ce: CancellationException) {
    throw ce
} catch (t: Throwable) {
    Result.failure(t)
}

/** Shared SHA-256 constant-time string comparison (never leaks string length via early return). */
object CoreSecurityUtils {
    fun constantTimeEquals(a: String, b: String): Boolean {
        val mdA = MessageDigest.getInstance("SHA-256").digest(a.toByteArray(Charsets.UTF_8))
        val mdB = MessageDigest.getInstance("SHA-256").digest(b.toByteArray(Charsets.UTF_8))
        return MessageDigest.isEqual(mdA, mdB)
    }
}

/**
 * Shared Home Assistant label-expansion helpers and `house_control` WebSocket subscription helpers
 * reused across `:app`, `:tv`, and `:wear` to avoid duplicating registry parsing or push wiring.
 */
object HaRegistryLabels {
    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it != "null" }

    private fun JsonObject.strList(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()

    fun expandEntityLabels(
        labels: List<JsonObject>,
        devices: List<JsonObject>,
        entities: List<JsonObject>,
    ): Map<String, Set<String>> {
        val labelTokens = HashMap<String, Set<String>>()
        for (l in labels) {
            val id = l.str("label_id")?.trim() ?: continue
            val name = l.str("name")?.trim().orEmpty()
            labelTokens[id] = buildSet {
                add(id.lowercase())
                if (name.isNotEmpty()) add(name.lowercase())
            }
        }
        fun expand(raw: List<String>): Set<String> = buildSet {
            for (r in raw) {
                val c = r.trim()
                if (c.isEmpty()) continue
                add(c.lowercase())
                labelTokens[c]?.let { addAll(it) }
            }
        }
        val devLabels = HashMap<String, Set<String>>()
        for (d in devices) {
            val did = d.str("id") ?: continue
            val exp = expand(d.strList("labels"))
            if (exp.isNotEmpty()) devLabels[did] = exp
        }
        val out = HashMap<String, Set<String>>()
        for (e in entities) {
            val eid = e.str("entity_id") ?: e.str("ei") ?: continue
            val own = expand(e.strList("labels").ifEmpty { e.strList("lb") })
            val fromDev = (e.str("device_id") ?: e.str("di"))?.let { devLabels[it] }.orEmpty()
            if (own.isNotEmpty() || fromDev.isNotEmpty()) out[eid] = out[eid].orEmpty() + own + fromDev
        }
        return out
    }
}

/**
 * Shared subscription registrar for `lovelace_updated` and `house_control/subscribe` events.
 */
object HaBrainSubscription {
    suspend fun registerLovelaceRefresh(
        nextId: () -> Int,
        pending: MutableMap<Int, CompletableDeferred<JsonElement>>,
        eventSubs: MutableMap<Int, (JsonObject) -> Unit>,
        sendText: (String) -> Unit,
        urlPath: String,
        scope: CoroutineScope,
        onConfigUpdated: suspend () -> Unit,
    ) {
        suspendRunCatching {
            val subId = nextId()
            val ack = CompletableDeferred<JsonElement>()
            var acked = false
            pending[subId] = ack
            eventSubs[subId] = { ev ->
                val hit = (ev["data"] as? JsonObject)?.get("url_path")?.let { (it as? JsonPrimitive)?.content }
                if (hit == urlPath) {
                    scope.launch(Dispatchers.IO) { suspendRunCatching { onConfigUpdated() } }
                }
            }
            try {
                sendText(HouseControlProtocol.subscribeEventFrame(subId, "lovelace_updated"))
                withTimeout(4_000L) { ack.await() }
                acked = true
            } finally {
                pending.remove(subId)
                if (!acked) eventSubs.remove(subId)
            }
        }
    }

    suspend fun probeAndSubscribe(
        pingRpc: suspend () -> Boolean,
        nextId: () -> Int,
        pending: MutableMap<Int, CompletableDeferred<JsonElement>>,
        eventSubs: MutableMap<Int, (JsonObject) -> Unit>,
        sendText: (String) -> Unit,
        scope: CoroutineScope,
        onActiveChanged: (Boolean) -> Unit,
        onSnapshot: (HouseControlProtocol.StateSnapshot) -> Unit,
        onDelta: (HouseControlProtocol.DeltaEvent) -> Unit,
        onSharedConfigReloadNeeded: suspend () -> Unit,
    ) {
        val pingOk = suspendRunCatching { pingRpc() }.getOrDefault(false)
        onActiveChanged(pingOk)
        if (!pingOk) return
        suspendRunCatching {
            val subId = nextId()
            val ack = CompletableDeferred<JsonElement>()
            var acked = false
            pending[subId] = ack
            eventSubs[subId] = { ev ->
                val delta = HouseControlProtocol.parseDeltaEvent(ev)
                onDelta(delta)
                if (delta.changed.any { it == "shared_config" || it == "promises" || it == "thermostats" }) {
                    scope.launch(Dispatchers.IO) { suspendRunCatching { onSharedConfigReloadNeeded() } }
                }
            }
            try {
                sendText(HouseControlProtocol.subscribeFrame(subId))
                val res = withTimeout(5_000L) { ack.await() } as? JsonObject
                acked = true
                if (res != null) onSnapshot(HouseControlProtocol.parseStateSnapshot(res))
            } finally {
                pending.remove(subId)
                if (!acked) eventSubs.remove(subId)
            }
        }
    }
}

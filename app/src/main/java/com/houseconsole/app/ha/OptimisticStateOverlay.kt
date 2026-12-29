package com.houseconsole.app.ha

import com.houseconsole.core.ha.CoreReliabilityAndRules
import com.houseconsole.core.ha.CoreReliabilityAndRules.CoverMotionEstimator
import com.houseconsole.core.ha.CoreReliabilityAndRules.ExpectedStatesTracker
import com.houseconsole.core.ha.CoreReliabilityAndRules.OrderOutcomeTracker
import com.houseconsole.core.ha.CoreReliabilityAndRules.TrackedOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.util.concurrent.atomic.AtomicLong

enum class ReceiptStatus(val label: String) {
    WAITING("Waiting"),
    CONFIRMED("Confirmed"),
    FAILED("Failed"),
}

data class CommandReceipt(
    val id: String,
    val entityId: String,
    val domain: String,
    val service: String,
    val label: String,
    val status: ReceiptStatus,
    val undoService: String? = null,
    val error: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * Runtime overlay tracking:
 * - Optimistic [ExpectedStatesTracker] holds (prevents Zigbee/cloud bounce-back for ~20s)
 * - [CoverMotionEstimator] smooth blind/shutter travel estimation
 * - [OrderOutcomeTracker] critical gate/lock/cover confirmation watchdogs (never re-dispatches pulses)
 * - Last-5 [CommandReceipt] tray for immediate Undo/Retry feedback
 */
class OptimisticStateOverlay {
    private val expected = ExpectedStatesTracker(holdMs = 20_000L)
    private val covers = CoverMotionEstimator(msPerPercent = 250L, graceMs = 20_000L)
    private val outcomes = OrderOutcomeTracker()
    private val seq = AtomicLong(1L)
    private val receipts = ArrayDeque<CommandReceipt>()

    private val _activeOutcomes = MutableStateFlow<List<TrackedOrder>>(emptyList())
    val activeOutcomes: StateFlow<List<TrackedOrder>> = _activeOutcomes.asStateFlow()

    private val _recentReceipts = MutableStateFlow<List<CommandReceipt>>(emptyList())
    val recentReceipts: StateFlow<List<CommandReceipt>> = _recentReceipts.asStateFlow()

    @Synchronized
    fun recordCommand(
        domain: String,
        service: String,
        entityId: String,
        data: JsonObject,
        currentEntity: Entity?,
    ) {
        val attrs = HashMap<String, JsonElement>()
        when (domain) {
            "light" -> when (service) {
                "turn_on" -> {
                    attrs["on"] = JsonPrimitive(true)
                    data["brightness"]?.let { attrs["brightness"] = it }
                    data["brightness_pct"]?.let { (it as? JsonPrimitive)?.doubleOrNull?.let { pct -> attrs["brightness"] = JsonPrimitive(((pct / 100.0) * 255.0).coerceIn(0.0, 255.0)) } }
                    data["color_temp_kelvin"]?.let { attrs["color_temp_kelvin"] = it }
                    data["rgb_color"]?.let { attrs["rgb_color"] = it }
                }
                "turn_off" -> attrs["on"] = JsonPrimitive(false)
            }
            "switch", "fan" -> when (service) {
                "turn_on" -> attrs["on"] = JsonPrimitive(true)
                "turn_off" -> attrs["on"] = JsonPrimitive(false)
            }
            "climate" -> {
                data["hvac_mode"]?.let { attrs["hvac_mode"] = it }
                data["temperature"]?.let { attrs["temperature"] = it }
                if (service == "turn_off") attrs["hvac_mode"] = JsonPrimitive("off")
            }
            "cover" -> {
                val curPct = currentEntity?.int("current_position") ?: if (currentEntity?.state == "closed") 0 else 100
                when (service) {
                    "open_cover" -> covers.start(entityId, curPct, 100)
                    "close_cover" -> covers.start(entityId, curPct, 0)
                    "stop_cover" -> covers.stop(entityId)
                    "set_cover_position" -> (data["position"] as? JsonPrimitive)?.intOrNull?.let { covers.start(entityId, curPct, it) }
                }
                val isPulse = service == "toggle"
                if (service in setOf("open_cover", "close_cover", "toggle")) {
                    outcomes.startTracking("ord_${seq.getAndIncrement()}", entityId, domain, service, currentEntity?.state, isPulse = isPulse)
                    _activeOutcomes.value = outcomes.active()
                }
            }
            "lock" -> {
                if (service in setOf("lock", "unlock")) {
                    outcomes.startTracking("ord_${seq.getAndIncrement()}", entityId, domain, service, currentEntity?.state, isPulse = false)
                    _activeOutcomes.value = outcomes.active()
                }
            }
        }
        if (attrs.isNotEmpty()) expected.expect(entityId, attrs)
        val undoSvc = when (domain to service) {
            "light" to "turn_on", "switch" to "turn_on", "fan" to "turn_on" -> "turn_off"
            "light" to "turn_off", "switch" to "turn_off", "fan" to "turn_off" -> "turn_on"
            "lock" to "lock" -> "unlock"
            "lock" to "unlock" -> "lock"
            "cover" to "open_cover" -> "close_cover"
            "cover" to "close_cover" -> "open_cover"
            else -> null
        }
        val prettyName = currentEntity?.name?.ifBlank { entityId.substringAfter('.') } ?: entityId.substringAfter('.')
        val receipt = CommandReceipt(
            id = "rcpt_${seq.getAndIncrement()}",
            entityId = entityId,
            domain = domain,
            service = service,
            label = "$prettyName · ${service.replace('_', ' ')}",
            status = ReceiptStatus.WAITING,
            undoService = undoSvc,
        )
        pushReceipt(receipt)
    }

    @Synchronized
    fun recordFailure(entityId: String, domain: String, service: String, error: String?) {
        val idx = receipts.indexOfFirst { it.entityId == entityId && it.service == service && it.status == ReceiptStatus.WAITING }
        if (idx >= 0) {
            receipts[idx] = receipts[idx].copy(status = ReceiptStatus.FAILED, error = error?.take(120) ?: "Command failed")
            _recentReceipts.value = receipts.toList()
        } else {
            pushReceipt(
                CommandReceipt(
                    id = "rcpt_${seq.getAndIncrement()}",
                    entityId = entityId,
                    domain = domain,
                    service = service,
                    label = "${entityId.substringAfter('.')} · ${service.replace('_', ' ')}",
                    status = ReceiptStatus.FAILED,
                    error = error?.take(120) ?: "Command failed",
                ),
            )
        }
    }

    @Synchronized
    fun dismissReceipt(id: String) {
        receipts.removeAll { it.id == id }
        _recentReceipts.value = receipts.toList()
    }

    private fun pushReceipt(r: CommandReceipt) {
        receipts.addFirst(r)
        while (receipts.size > 5) receipts.removeLast()
        _recentReceipts.value = receipts.toList()
    }

    @Synchronized
    fun onEntityStateChanged(entityId: String, state: String) {
        val hit = outcomes.onEntityState(entityId, state)
        if (hit.isNotEmpty()) _activeOutcomes.value = outcomes.active()
        var changed = false
        for (i in receipts.indices) {
            val r = receipts[i]
            if (r.entityId == entityId && r.status == ReceiptStatus.WAITING) {
                receipts[i] = r.copy(status = ReceiptStatus.CONFIRMED)
                changed = true
            }
        }
        if (changed) _recentReceipts.value = receipts.toList()
    }

    @Synchronized
    fun sweepTimeouts(): List<TrackedOrder> {
        val timedOut = outcomes.sweepTimeouts()
        if (timedOut.isNotEmpty()) _activeOutcomes.value = outcomes.active()
        return timedOut
    }

    @Synchronized
    fun dismissOutcome(id: String) {
        outcomes.dismiss(id)
        _activeOutcomes.value = outcomes.active()
    }

    @Synchronized
    fun forgetExpected(entityId: String) {
        expected.forget(entityId)
    }

    /** Applies optimistic held attributes and cover motion estimation to a raw HA [Entity]. */
    @Synchronized
    fun overlayEntity(entity: Entity): Entity {
        // Inject synthetic "on" / "hvac_mode" keys from raw HA state so ExpectedStatesTracker
        // matches HA confirmations instead of holding stale synthetic keys for 20s.
        val virtualInput: Map<String, JsonElement> = when (entity.domain) {
            "light", "switch", "fan" -> entity.attrs + ("on" to JsonPrimitive(entity.on))
            "climate" -> entity.attrs + ("hvac_mode" to JsonPrimitive(entity.state))
            else -> entity.attrs
        }
        val mergedAttrs = expected.view(entity.id, virtualInput)
        var nextState = entity.state
        var finalAttrs = entity.attrs
        if (mergedAttrs !== virtualInput) {
            val cleaned = mergedAttrs.toMutableMap()
            val synOn = (cleaned.remove("on") as? JsonPrimitive)?.content
            val synMode = (cleaned.remove("hvac_mode") as? JsonPrimitive)?.content
            if (entity.domain == "light" || entity.domain == "switch" || entity.domain == "fan") {
                synOn?.let { nextState = if (it == "true") "on" else "off" }
            } else if (entity.domain == "climate") {
                synMode?.let { nextState = it }
            }
            // Strip synthetic keys unless HA originally had them
            if ("on" !in entity.attrs) cleaned.remove("on")
            if ("hvac_mode" !in entity.attrs) cleaned.remove("hvac_mode")
            finalAttrs = JsonObject(cleaned)
        }
        if (entity.domain == "cover") {
            val rawPct = entity.int("current_position") ?: if (entity.state == "closed") 0 else 100
            val est = covers.view(entity.id, rawPct, entity.state)
            if (est.isEstimated) {
                val map = finalAttrs.toMutableMap()
                map["current_position"] = JsonPrimitive(est.positionPct)
                finalAttrs = JsonObject(map)
                nextState = when {
                    est.movingDirection > 0 -> "opening"
                    est.movingDirection < 0 -> "closing"
                    else -> entity.state
                }
            }
        }
        return if (nextState == entity.state && finalAttrs === entity.attrs) entity else entity.copy(state = nextState, attrs = finalAttrs)
    }

    @Synchronized
    fun clear() {
        expected.clear()
        covers.clear()
        outcomes.clear()
        receipts.clear()
        _activeOutcomes.value = emptyList()
        _recentReceipts.value = emptyList()
    }
}

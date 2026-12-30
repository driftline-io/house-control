package com.houseconsole.app.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.abs
import androidx.core.content.edit

/** Sort order for entity list tabs (AC, Covers, Devices). Defaults to most recently used first. */
enum class TabSortMode(val prefValue: String, val label: String) {
    RECENT("recent", "Recent"),
    ALPHA("alpha", "A–Z");

    fun next(): TabSortMode = if (this == RECENT) ALPHA else RECENT

    companion object {
        fun fromPref(raw: String?): TabSortMode =
            entries.firstOrNull { it.prefValue == raw } ?: RECENT
    }
}

private val INVALID_STATES = setOf("", "unavailable", "unknown")

/**
 * Extracts each entity's *real* most-recently-used epoch timestamp (seconds) from Home Assistant's
 * `history/history_during_period` response, ignoring hardware/MQTT reconnect blips
 * (`closed -> unavailable -> closed` or brief teardown glitches right before `unavailable`).
 *
 * Every ID in [queriedIds] gets an entry in the returned map (`0.0` if no genuine usage change
 * occurred in the history window), so reconnect-corrupted `entity.lastChanged` never overrides it.
 */
fun extractRealLastUsedFromHistory(
    queriedIds: Collection<String>,
    history: Map<String, List<JsonObject>>,
): Map<String, Double> {
    val out = LinkedHashMap<String, Double>(queriedIds.size)
    for (id in queriedIds) {
        if (id.isBlank()) continue
        out[id] = 0.0
    }
    for ((id, rawList) in history) {
        if (id.isBlank()) continue
        val sorted = rawList.sortedBy { (it["lu"] as? JsonPrimitive)?.doubleOrNull ?: 0.0 }
        val domain = id.substringBefore('.')
        var lastValidState: String? = null
        var lastTargetTemp: Double? = null
        var lastFanMode: String? = null
        var lastCoverPos: Int? = null
        var lastLightBri: Int? = null
        var lastRealTs = 0.0

        for (i in sorted.indices) {
            val item = sorted[i]
            val state = (item["s"] as? JsonPrimitive)?.content?.trim().orEmpty()
            val lu = (item["lu"] as? JsonPrimitive)?.doubleOrNull ?: continue
            if (state in INVALID_STATES) continue

            // Ignore brief teardown states emitted right (< 2s) before a device drops unavailable
            val next = sorted.getOrNull(i + 1)
            if (next != null) {
                val nextState = (next["s"] as? JsonPrimitive)?.content?.trim().orEmpty()
                val nextLu = (next["lu"] as? JsonPrimitive)?.doubleOrNull ?: lu
                if (nextState in INVALID_STATES && (nextLu - lu) in 0.0..2.0) {
                    continue
                }
            }

            val attrs = item["a"] as? JsonObject
            val targetTemp = (attrs?.get("temperature") as? JsonPrimitive)?.doubleOrNull
            val fanMode = (attrs?.get("fan_mode") as? JsonPrimitive)?.content
            val coverPos = (attrs?.get("current_position") as? JsonPrimitive)?.intOrNull
            val lightBri = if (domain == "light") (attrs?.get("brightness") as? JsonPrimitive)?.intOrNull else null

            if (lastValidState == null) {
                // Baseline state at start of history window (does not count as a recent change on its own)
                lastValidState = state
                lastTargetTemp = targetTemp
                lastFanMode = fanMode
                lastCoverPos = coverPos
                lastLightBri = lightBri
                continue
            }

            var genuineChange = state != lastValidState
            if (!genuineChange && domain == "climate") {
                if (targetTemp != null && lastTargetTemp != null && abs(targetTemp - lastTargetTemp) >= 0.1) {
                    genuineChange = true
                } else if (fanMode != null && lastFanMode != null && fanMode != lastFanMode) {
                    genuineChange = true
                }
            }
            if (!genuineChange && domain == "cover") {
                if (coverPos != null && lastCoverPos != null && abs(coverPos - lastCoverPos) >= 3) {
                    genuineChange = true
                }
            }
            if (!genuineChange && domain == "light") {
                if (lightBri != null && lastLightBri != null && abs(lightBri - lastLightBri) >= 8) {
                    genuineChange = true
                }
            }

            if (genuineChange && lu > lastRealTs) {
                lastRealTs = lu
            }
            lastValidState = state
            if (targetTemp != null) lastTargetTemp = targetTemp
            if (fanMode != null) lastFanMode = fanMode
            if (coverPos != null) lastCoverPos = coverPos
            if (lightBri != null) lastLightBri = lightBri
        }
        out[id] = lastRealTs
    }
    return out
}

/**
 * Pure recency helper combining local in-app touches, real HA history (filtering out reconnect
 * blips), and fallback `entity.lastChanged` (only used before history is loaded for that entity).
 */
fun effectiveLastUsedSec(
    entity: Entity?,
    localTouches: Map<String, Double>,
    historyTimes: Map<String, Double> = emptyMap(),
): Double {
    val id = entity?.id ?: return 0.0
    val localSec = localTouches[id]?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val haSec = if (historyTimes.containsKey(id)) {
        historyTimes[id]?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    } else {
        entity.lastChanged.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    }
    return maxOf(haSec, localSec)
}

/**
 * Pure recency helper for multi-entity device cards (Coffee, Pool, Washer, Dryer, Dishwasher).
 * [entityIds] should be control/state entities (not continuously drifting ambient sensors).
 * [activePowerIds] are power sensors included only while drawing >= [activeWattsThreshold] W
 * so standby wattage jitter never falsely bumps an idle appliance to the top.
 */
fun effectiveGroupLastUsedSec(
    entityIds: Collection<String>,
    entities: Map<String, Entity>,
    localTouches: Map<String, Double>,
    activePowerIds: Collection<String> = emptyList(),
    activeWattsThreshold: Double = 15.0,
    historyTimes: Map<String, Double> = emptyMap(),
): Double {
    var best = 0.0
    for (id in entityIds) {
        if (id.isBlank()) continue
        val e = entities[id]
        val localSec = localTouches[id]?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val haSec = if (historyTimes.containsKey(id)) {
            historyTimes[id]?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        } else {
            e?.lastChanged?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        }
        val score = maxOf(haSec, localSec)
        if (score > best) best = score
    }
    for (id in activePowerIds) {
        if (id.isBlank()) continue
        val e = entities[id] ?: continue
        val watts = e.state.toDoubleOrNull() ?: 0.0
        if (watts >= activeWattsThreshold) {
            val haSec = e.lastChanged.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            if (haSec > best) best = haSec
        }
    }
    return best
}

/** Sorts any list by [mode]: most recently used FIRST (descending, with A–Z tie-break) or pure A–Z. */
fun <T> sortByMode(
    items: List<T>,
    mode: TabSortMode,
    nameOf: (T) -> String,
    lastUsedSecOf: (T) -> Double,
): List<T> = when (mode) {
    TabSortMode.RECENT -> items.sortedWith(
        compareByDescending<T> { lastUsedSecOf(it) }.thenBy { nameOf(it).lowercase() },
    )
    TabSortMode.ALPHA -> items.sortedBy { nameOf(it).lowercase() }
}

/** Default pause before a toggled entity/room moves to its new sorted slot so users see clear tap feedback first. */
const val DEFAULT_REORDER_DELAY_MS = 2600L

/**
 * Pure helper: returns true only when [currentKeys] and [desiredKeys] contain the exact same
 * items in a different order (i.e. a state/recency re-sort rather than an initial load or filter change).
 */
fun <K> isPureReorder(currentKeys: List<K>, desiredKeys: List<K>): Boolean =
    currentKeys.size == desiredKeys.size &&
        currentKeys != desiredKeys &&
        currentKeys.toSet() == desiredKeys.toSet()

/**
 * Pure helper: renders the latest live [items] using [orderedKeys] so visual state updates
 * (on/off colors, progress bars, temperatures) appear immediately in-place while card order waits.
 */
fun <T, K> applyKeyOrder(
    items: List<T>,
    orderedKeys: List<K>,
    keyOf: (T) -> K,
): List<T> {
    if (items.isEmpty()) return emptyList()
    if (orderedKeys.isEmpty()) return items
    val byKey = items.associateBy(keyOf)
    val seen = HashSet<K>(items.size)
    return buildList(items.size) {
        for (k in orderedKeys) {
            val item = byKey[k] ?: continue
            if (seen.add(k)) add(item)
        }
        for (item in items) {
            if (seen.add(keyOf(item))) add(item)
        }
    }
}

/**
 * Holds visual card positions steady for [delayMs] after a state-driven re-sort so the user clearly
 * sees button/status feedback right under their finger before the card smoothly glides to its new slot.
 * Initial loads, item additions/removals, and [immediateKey] changes (e.g. toggling `Recent <-> A–Z`)
 * apply immediately with zero delay.
 */
@Composable
fun <T, K> rememberDelayedOrder(
    items: List<T>,
    keyOf: (T) -> K,
    delayMs: Long = DEFAULT_REORDER_DELAY_MS,
    immediateKey: Any = Unit,
): List<T> {
    val desiredKeys = remember(items) { items.map(keyOf) }
    var committedKeys by remember(immediateKey) { mutableStateOf(desiredKeys) }

    if (!isPureReorder(committedKeys, desiredKeys) && committedKeys != desiredKeys) {
        committedKeys = desiredKeys
    }

    LaunchedEffect(desiredKeys, immediateKey, delayMs) {
        if (isPureReorder(committedKeys, desiredKeys)) {
            delay(delayMs)
            committedKeys = desiredKeys
        }
    }

    return remember(items, committedKeys) { applyKeyOrder(items, committedKeys, keyOf) }
}

/**
 * Persists recent in-app interactions and tracks real live/historical HA usage timestamps
 * (filtering out `unavailable -> sameState` device reconnect blips).
 */
object EntityRecencyStore {
    private const val PREFS_NAME = "entity_recency"
    private const val MAX_ENTRIES = 200

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var prefs: SharedPreferences? = null
    private val rawMs = LinkedHashMap<String, Long>()
    private val lastValidState = HashMap<String, String>()
    private val lastTargetTemp = HashMap<String, Double>()
    private val lastCoverPos = HashMap<String, Int>()
    private val lastLightBri = HashMap<String, Int>()
    private var debounceJob: Job? = null
    private var hasPendingDebounce = false

    private val _touches = MutableStateFlow<Map<String, Double>>(emptyMap())
    val touches: StateFlow<Map<String, Double>> = _touches.asStateFlow()

    private val _historyTimes = MutableStateFlow<Map<String, Double>>(emptyMap())
    val historyTimes: StateFlow<Map<String, Double>> = _historyTimes.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            if (prefs != null) return
            val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = p
            p.all.forEach { (k, v) ->
                val ms = (v as? Number)?.toLong() ?: return@forEach
                if (k.isNotBlank() && ms > 0L) rawMs[k] = ms
            }
            _touches.value = snapshotLocked()
        }
    }

    /** Updates the real-history recency map extracted from Home Assistant recorder history. */
    fun updateFromHistory(queriedIds: Collection<String>, history: Map<String, List<JsonObject>>) {
        val extracted = extractRealLastUsedFromHistory(queriedIds, history)
        synchronized(lock) {
            val merged = _historyTimes.value.toMutableMap()
            merged.putAll(extracted)
            _historyTimes.value = merged
        }
    }

    /**
     * Watches live entity updates so genuine state/setpoint changes from wall switches,
     * remotes, automations, or other phones immediately record recency without being
     * fooled by `unavailable -> sameState` reconnect bursts. Visual card reordering is
     * held smoothly at the UI layer via [rememberDelayedOrder].
     */
    private val OBSERVED_DOMAINS = setOf("light", "climate", "cover", "vacuum", "switch", "input_boolean")

    fun observeEntities(entities: Map<String, Entity>, nowMs: Long = System.currentTimeMillis()) {
        if (entities.isEmpty()) return
        synchronized(lock) {
            val toWrite = mutableMapOf<String, Long>()
            for ((id, e) in entities) {
                val dom = e.domain
                if (dom !in OBSERVED_DOMAINS) continue
                val st = e.state.trim()
                if (st in INVALID_STATES) continue
                val prev = lastValidState[id]
                val temp = if (dom == "climate") e.double("temperature") else null
                val pos = if (dom == "cover") e.int("current_position") else null
                val bri = if (dom == "light") e.int("brightness") else null
                if (prev == null) {
                    lastValidState[id] = st
                    if (temp != null) lastTargetTemp[id] = temp
                    if (pos != null) lastCoverPos[id] = pos
                    if (bri != null) lastLightBri[id] = bri
                    continue
                }
                val genuine = st != prev ||
                    (temp != null && lastTargetTemp[id]?.let { abs(temp - it) >= 0.1 } == true) ||
                    (pos != null && lastCoverPos[id]?.let { abs(pos - it) >= 3 } == true) ||
                    (bri != null && lastLightBri[id]?.let { abs(bri - it) >= 8 } == true)
                lastValidState[id] = st
                if (temp != null) lastTargetTemp[id] = temp
                if (pos != null) lastCoverPos[id] = pos
                if (bri != null) lastLightBri[id] = bri
                if (genuine) {
                    rawMs[id] = nowMs
                    toWrite[id] = nowMs
                }
            }
            if (toWrite.isNotEmpty()) {
                val pruned = pruneLocked()
                prefs?.edit {
                    toWrite.forEach { (k, v) -> putLong(k, v) }
                    pruned.forEach { remove(it) }
                }
                if (!hasPendingDebounce) {
                    _touches.value = snapshotLocked()
                }
            }
        }
    }

    /**
     * Records a user interaction on [entityId]. Pass a non-zero [debounceMs] for rapid stepper
     * controls (`+`/`-`) so recency waits until the user stops tapping; tabs further delay visual
     * reordering via [rememberDelayedOrder] so single-tap feedback is always clearly visible first.
     */
    fun record(entityId: String, debounceMs: Long = 0L, nowMs: Long = System.currentTimeMillis()) {
        if (entityId.isBlank()) return
        recordAll(listOf(entityId), debounceMs = debounceMs, nowMs = nowMs)
    }

    /** Records a user interaction on multiple entities atomically in a single prefs write. */
    fun recordAll(entityIds: Collection<String>, debounceMs: Long = 0L, nowMs: Long = System.currentTimeMillis()) {
        val validIds = entityIds.filter { it.isNotBlank() }
        if (validIds.isEmpty()) return
        synchronized(lock) {
            validIds.forEach { rawMs[it] = nowMs }
            val prunedKeys = pruneLocked()
            prefs?.edit {
                validIds.forEach { putLong(it, nowMs) }
                prunedKeys.forEach { remove(it) }
            }
            if (debounceMs <= 0L) {
                debounceJob?.cancel()
                debounceJob = null
                hasPendingDebounce = false
                _touches.value = snapshotLocked()
            } else {
                hasPendingDebounce = true
                debounceJob?.cancel()
                debounceJob = scope.launch {
                    delay(debounceMs)
                    flush()
                }
            }
        }
    }

    /** Immediately publishes any pending debounced touches (e.g., when returning to a tab). */
    fun flush() {
        synchronized(lock) {
            if (!hasPendingDebounce) return
            debounceJob?.cancel()
            debounceJob = null
            hasPendingDebounce = false
            _touches.value = snapshotLocked()
        }
    }

    private fun pruneLocked(): List<String> {
        if (rawMs.size <= MAX_ENTRIES) return emptyList()
        val dropCount = rawMs.size - MAX_ENTRIES
        val oldest = rawMs.entries.sortedBy { it.value }.take(dropCount).map { it.key }
        oldest.forEach { rawMs.remove(it) }
        return oldest
    }

    private fun snapshotLocked(): Map<String, Double> =
        rawMs.mapValues { (_, ms) -> ms / 1000.0 }
}

/** Remembers and persists a tab's sort mode (`TabSortMode.RECENT` by default). */
@Composable
fun rememberTabSortMode(tabKey: String): MutableState<TabSortMode> {
    val ctx = LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences("app", Context.MODE_PRIVATE) }
    val prefName = "tab_sort_$tabKey"
    val state = remember(tabKey) {
        mutableStateOf(TabSortMode.fromPref(prefs.getString(prefName, null)))
    }
    return remember(tabKey, prefs, state) {
        object : MutableState<TabSortMode> {
            override var value: TabSortMode
                get() = state.value
                set(v) {
                    state.value = v
                    prefs.edit { putString(prefName, v.prefValue) }
                }
            override fun component1(): TabSortMode = value
            override fun component2(): (TabSortMode) -> Unit = { value = it }
        }
    }
}

/** Compact Tunet-style sort toggle pill (`Recent` ↔ `A–Z`) for tab headers. */
@Composable
fun TabSortPill(
    mode: TabSortMode,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(t.surface)
            .border(1.dp, t.border, shape)
            .clickable(onClickLabel = "Switch sort order") {
                EntityRecencyStore.flush()
                onToggle()
            }
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon(if (mode == TabSortMode.RECENT) "clock-outline" else "sort", t.accent, Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            mode.label,
            style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 0.6.sp, fontWeight = FontWeight.SemiBold),
            color = t.ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

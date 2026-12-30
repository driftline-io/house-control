package com.houseconsole.wear.core

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

@Serializable
data class WearFavoritePin(
    val entityId: String,
    val label: String = "",
)

enum class FavoriteKind { LIGHT, LOCK, CLIMATE, SCENE, COVER, SWITCH }

data class ResolvedWearFavorite(
    val slotIndex: Int,
    val entityId: String,
    val label: String,
    val stateLabel: String,
    val kind: FavoriteKind,
    val isActive: Boolean,
    val requiresHold: Boolean,
)

/**
 * Persists up to 4 pinned watch favorites for the Wear OS `2×2` Favorites Hub & Quick Tile.
 */
object WearFavoritesStore {
    private const val PREFS = "wear_favorites"
    private const val KEY_PINS = "pins_json"
    const val MAX_SLOTS = 4
    private val json = Json { ignoreUnknownKeys = true }

    fun loadPins(context: Context): List<WearFavoritePin> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PINS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<WearFavoritePin>>(raw) }.getOrDefault(emptyList()).take(MAX_SLOTS)
    }

    fun savePins(context: Context, pins: List<WearFavoritePin>) {
        val trimmed = pins.filter { it.entityId.isNotBlank() }.distinctBy { it.entityId }.take(MAX_SLOTS)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PINS, if (trimmed.isEmpty()) null else json.encodeToString(trimmed))
            .apply()
    }

    fun setSlot(context: Context, slotIndex: Int, pin: WearFavoritePin) {
        val cur = loadPins(context).toMutableList()
        while (cur.size <= slotIndex && cur.size < MAX_SLOTS) cur.add(WearFavoritePin(""))
        if (slotIndex in 0 until MAX_SLOTS) cur[slotIndex] = pin
        savePins(context, cur)
    }

    fun reset(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_PINS).apply()
    }
}

object WearFavoritesResolver {
    private val SUPPORTED_DOMAINS = setOf("light", "lock", "climate", "scene", "cover", "switch")

    fun candidateEntities(live: WearLiveState): List<WearEntity> {
        if (live.isLockedDown) return emptyList()
        return live.visibleEntities.values.filter { e ->
            e.available && e.domain in SUPPORTED_DOMAINS &&
                !(live.isRestricted && e.domain in setOf("lock", "cover"))
        }.sortedBy { it.name.lowercase() }
    }

    /** Resolves 4 `2×2` favorite tiles from pinned entries + smart defaults, enforcing access policies. */
    fun resolveSlots(
        live: WearLiveState,
        pins: List<WearFavoritePin>,
    ): List<ResolvedWearFavorite> {
        if (live.isLockedDown) return emptyList()
        val chosen = mutableListOf<WearEntity>()
        val labelsById = HashMap<String, String>()
        val seen = HashSet<String>()

        for (pin in pins.take(WearFavoritesStore.MAX_SLOTS)) {
            val e = live.visibleEntities[pin.entityId] ?: continue
            if (!e.available || e.domain !in SUPPORTED_DOMAINS) continue
            if (live.isRestricted && e.domain in setOf("lock", "cover")) continue
            if (seen.add(e.id)) {
                chosen += e
                if (pin.label.isNotBlank()) labelsById[e.id] = pin.label.trim()
            }
        }

        if (chosen.size < WearFavoritesStore.MAX_SLOTS) {
            val pool = candidateEntities(live)
            fun pickFirst(pred: (WearEntity) -> Boolean) {
                if (chosen.size >= WearFavoritesStore.MAX_SLOTS) return
                pool.firstOrNull { it.id !in seen && pred(it) }?.let { if (seen.add(it.id)) chosen += it }
            }
            pickFirst { it.domain == "light" && it.isOn }
            pickFirst { it.domain == "light" }
            if (!live.isRestricted) pickFirst { it.domain == "lock" }
            pickFirst { it.domain == "climate" }
            pickFirst { it.domain == "scene" }
            if (!live.isRestricted) pickFirst { it.domain == "cover" }
            pickFirst { it.domain == "switch" }
            while (chosen.size < WearFavoritesStore.MAX_SLOTS) {
                val next = pool.firstOrNull { it.id !in seen } ?: break
                if (seen.add(next.id)) chosen += next
            }
        }

        return chosen.take(WearFavoritesStore.MAX_SLOTS).mapIndexed { idx, e ->
            toResolved(idx, e, labelsById[e.id])
        }
    }

    private fun toResolved(idx: Int, e: WearEntity, customLabel: String?): ResolvedWearFavorite {
        val kind = when (e.domain) {
            "light" -> FavoriteKind.LIGHT
            "lock" -> FavoriteKind.LOCK
            "climate" -> FavoriteKind.CLIMATE
            "scene" -> FavoriteKind.SCENE
            "cover" -> FavoriteKind.COVER
            else -> FavoriteKind.SWITCH
        }
        val active = when (kind) {
            FavoriteKind.LOCK -> e.state == "locked"
            FavoriteKind.CLIMATE -> e.state != "off"
            FavoriteKind.COVER -> e.state == "open"
            FavoriteKind.SCENE -> false
            FavoriteKind.LIGHT, FavoriteKind.SWITCH -> e.isOn
        }
        val stateLabel = when (kind) {
            FavoriteKind.LOCK -> if (e.state == "locked") "Hold unlock" else "Unlocked"
            FavoriteKind.CLIMATE -> {
                val cur = e.dbl("current_temperature")?.roundToInt()?.let { "$it°" }
                if (e.state == "off") cur ?: "Off" else "${e.state.replaceFirstChar { it.uppercase() }}${cur?.let { " · $it" }.orEmpty()}"
            }
            FavoriteKind.COVER -> if (e.state == "open") "Open" else "Closed"
            FavoriteKind.SCENE -> "Run"
            FavoriteKind.LIGHT -> if (e.isOn) e.dbl("brightness")?.let { "${((it / 255.0) * 100.0).roundToInt().coerceIn(0, 100)}%" } ?: "On" else "Off"
            FavoriteKind.SWITCH -> if (e.isOn) "On" else "Off"
        }
        val requiresHold = (kind == FavoriteKind.LOCK && e.state == "locked") || (kind == FavoriteKind.COVER && e.state != "open")
        return ResolvedWearFavorite(
            slotIndex = idx,
            entityId = e.id,
            label = customLabel ?: e.name,
            stateLabel = stateLabel,
            kind = kind,
            isActive = active,
            requiresHold = requiresHold,
        )
    }
}

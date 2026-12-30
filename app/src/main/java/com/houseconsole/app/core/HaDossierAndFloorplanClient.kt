package com.houseconsole.app.core

import androidx.core.content.edit
import com.houseconsole.app.ha.HaSocket
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Sync client for hub-stored Home Dossier (`water_note`, `filter_note`, `breaker_note`, emergency contacts)
 * and 2D floorplan room pin metadata (`home_dossier` / `floorplan_meta` HA Brain capabilities).
 */
object HaDossierAndFloorplanClient {
    const val CMD_GET_DOSSIER = "house_control/get_home_dossier"
    const val CMD_SAVE_DOSSIER = "house_control/save_home_dossier"
    const val CMD_GET_FLOORPLAN_META = "house_control/get_floorplan_meta"
    const val CMD_SAVE_FLOORPLAN_META = "house_control/save_floorplan_meta"

    private val SENSITIVE_KEY_RX = Regex("(?i)(password|passcode|pin|secret|token|alarm_code|credential)")
    private val SENSITIVE_VAL_RX = Regex("(?i)(password\\s*[:=]|pin\\s*code|secret\\s*[:=]|hc1\\.|hcsec_|bearer\\s+[a-z0-9._-]+)")

    fun sanitizeFields(raw: Map<String, String>): Map<String, String> =
        raw.entries
            .filter { (k, v) -> !SENSITIVE_KEY_RX.containsMatchIn(k) && !SENSITIVE_VAL_RX.containsMatchIn(v) }
            .associate { (k, v) -> k.take(64) to v.take(1024) }

    suspend fun getHomeDossier(ha: HaSocket): Result<Map<String, String>> = runCatching {
        val res = ha.call(CMD_GET_DOSSIER, buildJsonObject {}) as? JsonObject ?: return@runCatching emptyMap()
        val obj = res["dossier"] as? JsonObject ?: return@runCatching emptyMap()
        val map = obj.entries.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.content?.let { k to it }
        }.toMap()
        sanitizeFields(map)
    }

    suspend fun saveHomeDossier(ha: HaSocket, dossier: Map<String, String>): Result<Unit> = runCatching {
        val clean = sanitizeFields(dossier)
        require(clean.size == dossier.size) { "Remove PINs, passwords, or tokens before syncing the Home Dossier." }
        ha.call(
            CMD_SAVE_DOSSIER,
            buildJsonObject {
                put("dossier", buildJsonObject {
                    clean.forEach { (k, v) -> put(k, v) }
                })
            },
        )
    }

    suspend fun getFloorplanMeta(ha: HaSocket): Result<JsonObject> = runCatching {
        val res = ha.call(CMD_GET_FLOORPLAN_META, buildJsonObject {}) as? JsonObject ?: return@runCatching JsonObject(emptyMap())
        res["meta"] as? JsonObject ?: JsonObject(emptyMap())
    }

    suspend fun saveFloorplanMeta(ha: HaSocket, meta: JsonObject): Result<Unit> = runCatching {
        ha.call(CMD_SAVE_FLOORPLAN_META, buildJsonObject { put("meta", meta) })
    }

    suspend fun pushLocalPinsToHub(context: android.content.Context, prefsName: String = "floorplan_custom_pins") {
        val app = runCatching { context.applicationContext as com.houseconsole.app.HouseApp }.getOrNull() ?: return
        if (!app.ha.isAdmin.value) return
        val sp = context.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
        val pins = buildJsonObject {
            sp.all.forEach { (k, v) ->
                if (k.startsWith("pin_") && v is String) {
                    val p = v.split(',')
                    val px = p.getOrNull(0)?.toDoubleOrNull()
                    val py = p.getOrNull(1)?.toDoubleOrNull()
                    if (px != null && py != null) {
                        put(k.removePrefix("pin_"), buildJsonObject {
                            put("x", JsonPrimitive(px.coerceIn(0.0, 1.0)))
                            put("y", JsonPrimitive(py.coerceIn(0.0, 1.0)))
                        })
                    }
                }
            }
        }
        saveFloorplanMeta(app.ha, buildJsonObject { put("floors", buildJsonObject { put("all", buildJsonObject { put("pins", pins) }) }) })
    }

    suspend fun syncPinsFromHub(context: android.content.Context, prefsName: String = "floorplan_custom_pins"): Boolean {
        val app = runCatching { context.applicationContext as com.houseconsole.app.HouseApp }.getOrNull() ?: return false
        val meta = getFloorplanMeta(app.ha).getOrNull() ?: return false
        val pins = ((meta["floors"] as? JsonObject)?.get("all") as? JsonObject)?.get("pins") as? JsonObject ?: return false
        val sp = context.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
        sp.edit {
            pins.forEach { (aid, el) ->
                val o = el as? JsonObject ?: return@forEach
                val x = (o["x"] as? JsonPrimitive)?.content?.toFloatOrNull()
                val y = (o["y"] as? JsonPrimitive)?.content?.toFloatOrNull()
                if (x != null && y != null) putString("pin_$aid", "${x.coerceIn(0.05f, 0.95f)},${y.coerceIn(0.05f, 0.95f)}")
            }
        }
        return true
    }
}

package com.houseconsole.app.house

import android.content.Context
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.ha.Auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/** Architectural room plan data linking rooms, lamps, and devices to Home Assistant. */
data class PlanRoom(val id: String, val name: String, val outdoor: Boolean, val rect: FloatArray? = null, val level: String? = null)
data class PlanLamp(val id: String, val name: String, val room: String, val entity: String?, val kelvin: Double?, val wled: String? = null)
data class PlanDevice(val id: String, val name: String, val room: String, val entity: String?, val evCharger: Boolean = false)
data class Place(val lat: Double, val lon: Double, val north: Double)
data class HomePlan(
    val name: String,
    val rooms: List<PlanRoom>,
    val lamps: List<PlanLamp>,
    val acs: List<PlanDevice>,
    val covers: List<PlanDevice>,
    val appliances: List<PlanDevice> = emptyList(),
    val doors: List<PlanDevice> = emptyList(),
    val place: Place?,
    val roomOrder: List<String>,
) {
    fun room(id: String) = rooms.firstOrNull { it.id == id }

    /** Maps every linked Home Assistant entity_id in the plan to its PlanRoom id. */
    fun entityRoomMap(): Map<String, String> = buildMap {
        for (l in lamps) {
            if (!l.entity.isNullOrEmpty() && l.room.isNotEmpty()) put(l.entity, l.room)
            if (!l.wled.isNullOrEmpty() && l.room.isNotEmpty()) put(l.wled, l.room)
        }
        for (a in acs) if (!a.entity.isNullOrEmpty() && a.room.isNotEmpty()) put(a.entity, a.room)
        for (c in covers) if (!c.entity.isNullOrEmpty() && c.room.isNotEmpty()) put(c.entity, c.room)
        for (ap in appliances) if (!ap.entity.isNullOrEmpty() && ap.room.isNotEmpty()) put(ap.entity, ap.room)
        for (d in doors) if (!d.entity.isNullOrEmpty() && d.room.isNotEmpty()) put(d.entity, d.room)
    }
}

class PlanRepo(context: Context, private val http: OkHttpClient, private val auth: Auth) {
    private val file = File(context.filesDir, "plan.json")
    private val _plan = MutableStateFlow(runCatching { parse(file.readText()) }.getOrNull())
    val plan: StateFlow<HomePlan?> = _plan

    private val safeHttp: OkHttpClient by lazy { http.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        val base = Endpoints.house(http) ?: return@withContext
        val url = "$base/api/boot"
        val req = Request.Builder().url(url).apply {
            if (Endpoints.isTrustedCompanionOrigin(url)) runCatching { header("Authorization", "Bearer ${auth.token()}") }
        }.build()
        val text = safeHttp.newCall(req).execute().use { if (!it.isSuccessful) error("HTTP ${it.code}"); it.body.string() }
        val p = parse(text)
        file.writeText(text)
        _plan.value = p
    }

    private fun parse(text: String): HomePlan {
        val boot = Json.parseToJsonElement(text).jsonObject
        val raw = boot["raw"] as JsonObject
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.content
        fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
        val rooms = (raw["rooms"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { rm ->
            val id = rm.s("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PlanRoom(id, rm.s("name") ?: id, rm.s("outdoor") == "true", (rm["rect"] as? JsonArray)?.mapNotNull { v -> (v as? JsonPrimitive)?.doubleOrNull?.toFloat() }?.takeIf { r -> r.size == 4 }?.toFloatArray(), rm.s("level"))
        }
        val lamps = (raw["lights"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { l ->
            val id = l.s("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val link = l["link"] as? JsonObject
            val wled = l["wled"] as? JsonObject
            val linkId = link?.takeIf { it.s("service") == "homeassistant" }?.s("id")
            val wledId = wled?.takeIf { it.s("service") == "homeassistant" }?.s("id")
            PlanLamp(id, l.s("name") ?: "", l.s("room") ?: "", linkId ?: wledId, l.d("kelvin"), wledId)
        }
        fun devices(key: String) = (raw[key] as? JsonArray).orEmpty().map { it.jsonObject }.map { d ->
            val link = d["link"] as? JsonObject
            val ent = d.s("entity") ?: link?.takeIf { it.s("service") == "homeassistant" }?.s("id")
            PlanDevice(d.s("id") ?: "", d.s("name") ?: "", d.s("room") ?: "", ent)
        }
        val acs = devices("acs")
        val covers = devices("covers")
        fun findRoomAt(x: Float, z: Float, level: String?): String {
            val candidates = rooms.filter { it.rect != null && (level == null || it.level == level) }.ifEmpty { rooms.filter { it.rect != null } }
            candidates.firstOrNull { rm ->
                val r = rm.rect!!
                x >= r[0] && x <= r[0] + r[2] && z >= r[1] && z <= r[1] + r[3]
            }?.let { return it.id }
            return candidates.minByOrNull { rm ->
                val r = rm.rect!!
                val cx = r[0] + r[2] / 2f; val cz = r[1] + r[3] / 2f
                (x - cx) * (x - cx) + (z - cz) * (z - cz)
            }?.id ?: ""
        }
        val appliances = (raw["furniture"] as? JsonArray).orEmpty().map { it.jsonObject }.mapNotNull { f ->
            val link = f["link"] as? JsonObject
            val ent = f.s("entity") ?: link?.takeIf { it.s("service") == "homeassistant" }?.s("id") ?: return@mapNotNull null
            val pos = (f["pos"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.toFloat() }
            val rm = f.s("room")?.takeIf { it.isNotEmpty() } ?: if (pos != null && pos.size >= 2) findRoomAt(pos[0], pos[1], f.s("level")) else ""
            val nm = f.s("name") ?: ""
            val isEv = "${f.s("id").orEmpty()} $nm $ent".lowercase().let { "ev" in it && ("charg" in it || "wallbox" in it) || "wallbox" in it }
            PlanDevice(f.s("id") ?: "", nm, rm, ent, evCharger = isEv)
        }
        val doors = (raw["openings"] as? JsonArray).orEmpty().map { it.jsonObject }.mapNotNull { o ->
            val link = o["link"] as? JsonObject
            val ent = o.s("entity") ?: o.s("sensor") ?: link?.takeIf { it.s("service") == "homeassistant" }?.s("id") ?: return@mapNotNull null
            val from = (o["from"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.toFloat() }
            val to = (o["to"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.toFloat() }
            val rm = o.s("room")?.takeIf { it.isNotEmpty() } ?: if (from != null && to != null && from.size >= 2 && to.size >= 2) {
                findRoomAt((from[0] + to[0]) / 2f, (from[1] + to[1]) / 2f, o.s("level"))
            } else ""
            PlanDevice(o.s("id") ?: "", o.s("name") ?: "", rm, ent)
        }
        val loc = raw["location"] as? JsonObject
        val place = loc?.let { Place(it.d("lat") ?: return@let null, it.d("lon") ?: return@let null, it.d("north") ?: 0.0) }
        val order = (boot["roomOrder"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
        return HomePlan(raw.s("name") ?: "Home", rooms, lamps, acs, covers, appliances, doors, place, order)
    }
}

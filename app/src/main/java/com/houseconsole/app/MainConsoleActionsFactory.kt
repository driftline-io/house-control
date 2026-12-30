package com.houseconsole.app

import android.util.Log
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ui.ApplianceActions
import com.houseconsole.app.ui.ClimateActions
import com.houseconsole.app.ui.CoverActions
import com.houseconsole.app.ui.EntityRecencyStore
import com.houseconsole.app.ui.MediaActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Cohesive factory creating domain action handlers for `MainActivity`. */
internal object MainConsoleActionsFactory {
    fun covers(app: HouseApp, runHa: (String, suspend () -> Unit) -> Unit) = object : CoverActions {
        override fun open(id: String) { EntityRecencyStore.record(id); runHa("open $id") { app.ha.callService("cover", "open_cover", id) } }
        override fun close(id: String) { EntityRecencyStore.record(id); runHa("close $id") { app.ha.callService("cover", "close_cover", id) } }
        override fun stop(id: String) { EntityRecencyStore.record(id); runHa("stop $id") { app.ha.callService("cover", "stop_cover", id) } }
        override fun position(id: String, pct: Int) { EntityRecencyStore.record(id); runHa("position $id") { app.ha.callService("cover", "set_cover_position", id, JsonObject(mapOf("position" to JsonPrimitive(pct)))) } }
    }

    fun media(app: HouseApp, runHa: (String, suspend () -> Unit) -> Unit) = object : MediaActions {
        override fun call(id: String, service: String) = runHa("media $service $id") { app.ha.callService("media_player", service, id) }
        override fun volume(id: String, v: Float) { app.volumeCoordinator.enqueueVolume(id, v) }
        override fun mute(id: String, muted: Boolean) = runHa("mute $id") { app.ha.callService("media_player", "volume_mute", id, JsonObject(mapOf("is_volume_muted" to JsonPrimitive(muted)))) }
        override fun selectSource(id: String, source: String) = runHa("source $id") { app.ha.callService("media_player", "select_source", id, JsonObject(mapOf("source" to JsonPrimitive(source)))) }
        override fun selectSoundMode(id: String, mode: String) = runHa("sound mode $id") { app.ha.callService("media_player", "select_sound_mode", id, JsonObject(mapOf("sound_mode" to JsonPrimitive(mode)))) }
        override fun join(leaderId: String, memberIds: List<String>) = runHa("join speakers") {
            app.ha.callService("media_player", "join", leaderId, JsonObject(mapOf("group_members" to JsonArray(memberIds.map { JsonPrimitive(it) }))))
        }
        override fun unjoin(memberId: String) = runHa("unjoin $memberId") { app.ha.callService("media_player", "unjoin", memberId) }
    }

    fun appliances(app: HouseApp, runHa: (String, suspend () -> Unit) -> Unit) = object : ApplianceActions {
        override fun toggle(id: String) { EntityRecencyStore.record(id); runHa("toggle $id") { app.ha.callService(id.substringBefore('.'), "toggle", id) } }
        override fun press(id: String) { EntityRecencyStore.record(id); runHa("press $id") { app.ha.callService("button", "press", id) } }
        override fun number(id: String, v: Double) { EntityRecencyStore.record(id, debounceMs = 1800L); runHa("set $id") { app.ha.callService("number", "set_value", id, JsonObject(mapOf("value" to JsonPrimitive(v)))) } }
        override fun vacuum(id: String, service: String) {
            EntityRecencyStore.record(id.substringBefore('|'))
            runHa("vacuum $service") {
                if (service == "set_fan_speed") {
                    val (v, sp) = id.split('|')
                    app.ha.callService("vacuum", service, v, JsonObject(mapOf("fan_speed" to JsonPrimitive(sp))))
                } else app.ha.callService("vacuum", service, id)
            }
        }
    }

    fun climate(
        app: HouseApp,
        scope: CoroutineScope,
        onError: (String?) -> Unit,
        clearOverride: (String) -> Unit,
        currentOpenClimate: () -> String?,
    ) = object : ClimateActions {
        fun go(label: String, b: suspend () -> Unit) {
            onError(null)
            scope.launch {
                runCatching { b() }.onFailure { err ->
                    Log.w("Climate", "$label failed: ${err.message}", err)
                    onError(err.message ?: "Home Assistant refused $label")
                }
            }
        }
        fun d(vararg p: Pair<String, Any>) = JsonObject(p.associate { (k, v) -> k to when (v) { is Number -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) } })
        override fun toggle(id: String) {
            EntityRecencyStore.record(id)
            if (app.ha.entities.value[id]?.state != "off") clearOverride(id)
            go("toggle $id") { app.ha.callService("climate", "toggle", id) }
        }
        override fun setTemp(id: String, v: Double) { EntityRecencyStore.record(id, debounceMs = 1800L); go("set_temperature $id") { app.ha.callService("climate", "set_temperature", id, d("temperature" to v)) } }
        override fun setMode(id: String, m: String) {
            EntityRecencyStore.record(id)
            if (m.equals("off", ignoreCase = true)) clearOverride(id)
            go("set_hvac_mode $id -> $m") { app.ha.callService("climate", "set_hvac_mode", id, d("hvac_mode" to m)) }
        }
        override fun setFan(id: String, f: String) { EntityRecencyStore.record(id); go("set_fan_mode $id -> $f") { app.ha.callService("climate", "set_fan_mode", id, d("fan_mode" to f)) } }
        override fun startTimer(timer: String, minutes: Int) { currentOpenClimate()?.let { EntityRecencyStore.record(it) }; go("timer.start $timer") { app.ha.service("timer", "start", d("entity_id" to timer, "duration" to "%02d:%02d:00".format(minutes / 60, minutes % 60))) } }
        override fun cancelTimer(timer: String) { currentOpenClimate()?.let { EntityRecencyStore.record(it) }; go("timer.cancel $timer") { app.ha.callService("timer", "cancel", timer) } }
        override fun toggleHold(boolean: String) { currentOpenClimate()?.let { EntityRecencyStore.record(it) }; go("toggle $boolean") { app.ha.callService("input_boolean", "toggle", boolean) } }
        override fun setHoldCeiling(number: String, v: Double) { currentOpenClimate()?.let { EntityRecencyStore.record(it, debounceMs = 1800L) }; go("set_value $number") { app.ha.callService("input_number", "set_value", number, d("value" to v)) } }
        override fun setHoldEnd(datetime: String, hhmm: String) { currentOpenClimate()?.let { EntityRecencyStore.record(it) }; go("set_datetime $datetime") { app.ha.callService("input_datetime", "set_datetime", datetime, d("time" to "$hhmm:00")) } }
    }
}

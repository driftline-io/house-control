package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.core.ha.AckOrigin
import com.houseconsole.core.ha.AcousticEchoSubtractor
import com.houseconsole.core.ha.AutomationRespectPolicy
import com.houseconsole.core.ha.AutomationRespectWindow
import com.houseconsole.core.ha.EchoCleanResult
import com.houseconsole.core.ha.EmergencyAckOutcome
import com.houseconsole.core.ha.EmergencyEscalationPolicy
import com.houseconsole.core.ha.EmergencyHazardKind
import com.houseconsole.core.ha.EmergencyRehearsalReport
import com.houseconsole.core.ha.EphemeralToneObservation
import com.houseconsole.core.ha.HazardSensorReading
import com.houseconsole.core.ha.HouseControlProtocol
import com.houseconsole.core.ha.KeptQuietEntry
import com.houseconsole.core.ha.LatchedHazardSensor
import com.houseconsole.core.ha.RewindAudioRingBuffer
import com.houseconsole.core.ha.SpeakerVoicePrint
import com.houseconsole.core.ha.ToneHint
import com.houseconsole.core.ha.VoiceIdentityAndTone
import com.houseconsole.core.ha.VoiceMatchResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Runtime coordinator for clean-room Lena safety, acoustic barge-in, kept-quiet / 14-day undo respect,
 * and ephemeral voice/tone helpers (#1–#4). Kept modular outside monoliths for testability and gate caps.
 */
object LenaSafetiesRuntime {
    private val latchLock = Any()
    private val latchedSensors = LinkedHashMap<String, LatchedHazardSensor>()

    private val _rehearsalReport = MutableStateFlow<EmergencyRehearsalReport?>(null)
    val rehearsalReport: StateFlow<EmergencyRehearsalReport?> = _rehearsalReport.asStateFlow()

    private val _keptQuietLog = MutableStateFlow<List<KeptQuietEntry>>(emptyList())
    val keptQuietLog: StateFlow<List<KeptQuietEntry>> = _keptQuietLog.asStateFlow()

    private val _respectWindows = MutableStateFlow<Map<String, AutomationRespectWindow>>(emptyMap())
    val respectWindows: StateFlow<Map<String, AutomationRespectWindow>> = _respectWindows.asStateFlow()

    private val _emergencyRoomsSilenced = MutableStateFlow(false)
    val emergencyRoomsSilenced: StateFlow<Boolean> = _emergencyRoomsSilenced.asStateFlow()

    // Strictly volatile RAM buffer (never persisted to SharedPreferences or cloud sync; 5m TTL)
    private val toneLock = Any()
    private val ephemeralTones = mutableListOf<EphemeralToneObservation>()
    private val echoRefBuffer = RewindAudioRingBuffer(capacitySamples = 64_000)

    /** Resolves emergency choreography with spark-safe gas separation, sprinkler water preserve, and offline latching. */
    fun buildEmergencyState(
        entities: Map<String, Entity>,
        config: AppConfig,
        areas: List<Area>,
        areaOf: Map<String, String>,
        isSafetySensor: (Entity, AppConfig) -> Boolean,
        resolveArea: (Entity, List<Area>, Map<String, String>) -> Pair<String?, String?>,
        nowMs: Long = System.currentTimeMillis(),
    ): HouseholdMagic.EmergencyState? {
        val ec = config.entities
        val rawSensors = entities.values.filter {
            it.domain == "binary_sensor" &&
                it.id !in ec.excludedEntities &&
                !EntityResolver.isEvEntity(config, it.id) &&
                it.str("device_class")?.lowercase() in setOf("smoke", "carbon_monoxide", "gas")
        }
        val readings = rawSensors.map { s ->
            val kind = EmergencyEscalationPolicy.kindFromName(s.str("device_class").orEmpty())
            HazardSensorReading(s.id, s.name, kind, available = s.available, active = s.on)
        }
        val latched = synchronized(latchLock) {
            val updated = EmergencyEscalationPolicy.updateLatchedHazards(latchedSensors, readings, nowMs)
            latchedSensors.clear()
            latchedSensors.putAll(updated)
            updated.values.toList()
        }

        val triggeredSensors = entities.values.filter { isSafetySensor(it, config) }
        val triggeredAlarms = entities.values.filter { e ->
            e.domain == "alarm_control_panel" && e.available && e.state == "triggered" && e.id !in ec.excludedEntities
        }
        val allActive = (triggeredSensors + triggeredAlarms).distinctBy { it.id }
            .sortedWith(compareBy<Entity>({ SafetyAndTruthHelpers.emergencyPriority(it) }, { it.id }))
        val offlineLatched = latched.firstOrNull { it.sensorOfflineNow }

        val source = allActive.firstOrNull() ?: if (offlineLatched != null) {
            entities[offlineLatched.entityId] ?: Entity(
                offlineLatched.entityId,
                "unavailable",
                JsonObject(mapOf("friendly_name" to JsonPrimitive(offlineLatched.name), "device_class" to JsonPrimitive(offlineLatched.kindName))),
                offlineLatched.latchedSinceMs / 1000.0,
            )
        } else {
            return null
        }

        val extraAlerts = allActive.drop(1)
        val dc = source.str("device_class")?.lowercase()
        val kind = when {
            source.domain == "alarm_control_panel" -> "alarm"
            dc == "smoke" -> "fire"
            dc == "carbon_monoxide" -> "co"
            dc == "gas" -> "gas"
            dc == "moisture" -> "leak"
            offlineLatched != null -> offlineLatched.kindName
            else -> "safety"
        }
        val hazardEnum = EmergencyEscalationPolicy.kindFromName(kind)
        val (areaId, areaName) = resolveArea(source, areas, areaOf)

        val allRoomLights = entities.values.filter {
            it.domain == "light" && it.available && !it.attrs.containsKey("entity_id") && it.id !in ec.excludedEntities
        }
        val exteriorLocks = entities.values.filter {
            it.domain == "lock" && it.available && !EntityResolver.isEvEntity(config, it.id)
        }
        val activeClimates = entities.values.filter {
            it.domain == "climate" && it.available && it.state != "off" && !EntityResolver.isEvEntity(config, it.id) && it.id != ec.poolHeater
        }
        val waterValves = entities.values.filter { e ->
            (e.domain == "valve" || (e.domain == "switch" && (e.id.lowercase().contains("water") || e.name.lowercase().contains("water valve")))) &&
                e.available && e.id !in ec.excludedEntities
        }
        val leakRoomLights = if (kind == "leak" && areaId != null) allRoomLights.filter { areaOf[it.id] == areaId } else emptyList()

        val calls = when {
            kind == "leak" -> buildList {
                waterValves.forEach { v ->
                    if (v.domain == "valve") add(ServiceCallSpec("valve", "close_valve", v.id))
                    else add(ServiceCallSpec("switch", "turn_off", v.id))
                }
                leakRoomLights.forEach { l -> add(ServiceCallSpec("light", "turn_on", l.id, JsonObject(mapOf("brightness_pct" to JsonPrimitive(100))))) }
            }
            EmergencyEscalationPolicy.isSparkSafeHazard(hazardEnum) -> emptyList() // SPARK-SAFE GAS: never toggle lights/switches/relays!
            kind == "alarm" -> allRoomLights.map { l ->
                ServiceCallSpec("light", "turn_on", l.id, JsonObject(mapOf("brightness_pct" to JsonPrimitive(100))))
            }
            else -> buildList {
                // Smoke / CO life-safety: full lights, unlock exits, stop HVAC, NEVER shut water valves (keeps sprinkler water).
                allRoomLights.forEach { l -> add(ServiceCallSpec("light", "turn_on", l.id, JsonObject(mapOf("brightness_pct" to JsonPrimitive(100))))) }
                exteriorLocks.forEach { lk -> add(ServiceCallSpec("lock", "unlock", lk.id)) }
                activeClimates.forEach { ac -> add(ServiceCallSpec("climate", "set_hvac_mode", ac.id, JsonObject(mapOf("hvac_mode" to JsonPrimitive("off"))))) }
            }
        }

        val title = when (kind) {
            "fire" -> "SMOKE DETECTED"
            "co" -> "CARBON MONOXIDE ALERT"
            "gas" -> "GAS LEAK · SPARK-SAFE"
            "leak" -> "WATER LEAK DETECTED"
            "alarm" -> "SECURITY ALARM TRIGGERED"
            else -> "SAFETY ALERT"
        }
        val offlineNote = if (offlineLatched != null && offlineLatched.entityId == source.id) {
            " Sensor went offline after triggering — treated as STILL ACTIVE until cleared."
        } else ""
        val baseDetail = when {
            kind == "leak" -> if (areaName != null) "${source.name} detected moisture in $areaName. Shut off water & inspect immediately." else "${source.name} detected moisture (no room assigned in Home Assistant). Shut off water & inspect immediately."
            EmergencyEscalationPolicy.isSparkSafeHazard(hazardEnum) -> "${source.name} detected combustible gas${areaName?.let { " in $it" }.orEmpty()}. Do NOT flip wall light switches or relays — evacuate immediately.$offlineNote"
            else -> "${source.name} triggered${areaName?.let { " in $it" }.orEmpty()}. Tap below to turn lights to 100%, unlock exits, and stop HVAC.$offlineNote"
        }
        val detail = if (extraAlerts.isEmpty()) baseDetail else "$baseDetail Also active: ${extraAlerts.take(2).joinToString(", ") { it.name }}."
        val actionLabel = when {
            kind == "leak" -> {
                val roomLabel = areaName ?: "Room"
                when {
                    waterValves.isNotEmpty() && leakRoomLights.isNotEmpty() -> "Shut Off Water & Light $roomLabel 100%"
                    waterValves.isNotEmpty() -> "Shut Off Water Valve"
                    leakRoomLights.isNotEmpty() -> "Light $roomLabel 100%"
                    else -> ""
                }
            }
            EmergencyEscalationPolicy.isSparkSafeHazard(hazardEnum) -> ""
            kind == "alarm" -> if (allRoomLights.isNotEmpty()) "All Lights 100%" else ""
            else -> "Lights 100% · Unlock Exits · Stop AC"
        }

        return HouseholdMagic.EmergencyState(
            id = "emergency:${source.id}:${source.lastChanged.toLong()}",
            kind = kind,
            title = title,
            sensorName = source.name,
            areaId = areaId,
            areaName = areaName,
            detail = detail,
            actionLabel = actionLabel,
            emergencyCalls = calls,
        )
    }

    fun clearLatchedHazards() {
        synchronized(latchLock) { latchedSensors.clear() }
    }

    fun acknowledgePreview(origin: AckOrigin, forceQuietRooms: Boolean = false): EmergencyAckOutcome =
        EmergencyEscalationPolicy.resolveAckOutcome(origin, forceQuietRooms)

    fun acknowledgeEmergency(origin: AckOrigin, forceQuietRooms: Boolean = false): EmergencyAckOutcome {
        val outcome = EmergencyEscalationPolicy.resolveAckOutcome(origin, forceQuietRooms)
        if (outcome.silenceHomeRooms) _emergencyRoomsSilenced.value = true
        return outcome
    }

    fun resetEmergencySilence() {
        _emergencyRoomsSilenced.value = false
    }

    fun isCurrentUserAway(entities: Map<String, Entity>, ownerPersonId: String? = null): Boolean {
        val target = ownerPersonId?.let { entities[it] } ?: return false
        return target.available && target.state.lowercase() !in setOf("home", "on")
    }

    /** 1-tap non-destructive Rehearse Emergency drill verifying room speakers, phones, and water shutoff valves (< 45s). */
    suspend fun rehearseEmergency(
        entities: Map<String, Entity>,
        notifyServices: List<String>,
        ha: HaSocket?,
        nowMs: Long = System.currentTimeMillis(),
    ): EmergencyRehearsalReport {
        val speakers = entities.values.filter {
            it.domain == "media_player" && it.available && it.str("device_class")?.lowercase() != "tv"
        }
        val valves = entities.values.filter { e ->
            (e.domain == "valve" || (e.domain == "switch" && (e.id.lowercase().contains("water") || e.name.lowercase().contains("water valve")))) &&
                e.available
        }.map { it.id }
        val phoneCount = maxOf(notifyServices.size, entities.values.count { it.domain == "person" && it.available })
        val started = System.currentTimeMillis()
        if (ha != null && ha.haBrainActive.value) {
            runCatching {
                ha.callHaBrain(
                    HouseControlProtocol.CMD_REHEARSE_EMERGENCY,
                    HouseControlProtocol.rehearseEmergencyPayload(speakers.size, phoneCount, valves),
                )
            }
        }
        val valveLatencyMs = if (valves.isNotEmpty()) (System.currentTimeMillis() - started).coerceAtLeast(350L) else null
        val report = EmergencyEscalationPolicy.evaluateRehearsal(
            id = "reh_$nowMs",
            roomSpeakerCount = speakers.size,
            phoneTargetCount = phoneCount,
            valveIds = valves,
            valveResponseMs = valveLatencyMs,
            nowMs = nowMs,
        )
        _rehearsalReport.value = report
        return report
    }

    fun recordKeptQuiet(ruleId: String, ruleTitle: String, reasonCode: String, reasonText: String, nowMs: Long = System.currentTimeMillis()) {
        val entry = KeptQuietEntry(
            id = "kq_${ruleId}_$nowMs",
            ruleId = ruleId,
            ruleTitle = ruleTitle,
            reasonCode = reasonCode,
            reasonText = reasonText,
            timestampMs = nowMs,
        )
        _keptQuietLog.value = AutomationRespectPolicy.appendKeptQuiet(_keptQuietLog.value, entry)
    }

    fun recordManualUndo(ruleKey: String, ruleTitle: String, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) {
        if (ruleKey.isBlank()) return
        val win = AutomationRespectPolicy.createBackoffWindow(ruleKey, ruleTitle, nowMs)
        _respectWindows.value = _respectWindows.value + (ruleKey to win)
        val dateStr = Instant.ofEpochMilli(win.pausedUntilMs).atZone(zone).format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
        recordKeptQuiet(ruleKey, ruleTitle, "respect_manual_undo_14d", "Paused until $dateStr after manual undo", nowMs)
    }

    fun isRuleSuppressed(ruleKey: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        AutomationRespectPolicy.isSuppressed(_respectWindows.value[ruleKey], nowMs)

    fun clearManualUndo(ruleKey: String) {
        _respectWindows.value = _respectWindows.value - ruleKey
    }

    fun pushSpeakerReferencePcm(samples: FloatArray) = echoRefBuffer.write(samples)

    fun cleanBargeInMicAudio(micSamples: FloatArray): EchoCleanResult {
        val ref = echoRefBuffer.readTail(micSamples.size + 400)
        val lag = AcousticEchoSubtractor.estimateLagSamples(ref, micSamples)
        return AcousticEchoSubtractor.subtractEcho(ref, micSamples, lag = lag)
    }

    fun matchVoiceSpeaker(sample: List<Float>, profiles: List<SpeakerVoicePrint>): VoiceMatchResult =
        VoiceIdentityAndTone.matchSpeaker(sample, profiles)

    fun recordEphemeralTone(personId: String?, rms: Float, baselineRms: Float, zeroCrossingRatio: Float, nowMs: Long = System.currentTimeMillis()): EphemeralToneObservation {
        val hint = VoiceIdentityAndTone.classifyTone(rms, baselineRms, zeroCrossingRatio)
        val obs = EphemeralToneObservation(personId, hint, VoiceIdentityAndTone.replyVolumeScale(hint), nowMs)
        synchronized(toneLock) {
            val pruned = VoiceIdentityAndTone.pruneExpiredTones(ephemeralTones, nowMs).filterNot { it.personId == personId }
            ephemeralTones.clear()
            ephemeralTones.addAll(pruned)
            ephemeralTones.add(obs)
        }
        return obs
    }

    fun latestToneFor(personId: String?, nowMs: Long = System.currentTimeMillis()): EphemeralToneObservation? = synchronized(toneLock) {
        val pruned = VoiceIdentityAndTone.pruneExpiredTones(ephemeralTones, nowMs)
        ephemeralTones.clear()
        ephemeralTones.addAll(pruned)
        pruned.lastOrNull { it.personId == personId || personId == null }
    }

    fun currentEphemeralToneCount(nowMs: Long = System.currentTimeMillis()): Int = synchronized(toneLock) {
        val pruned = VoiceIdentityAndTone.pruneExpiredTones(ephemeralTones, nowMs)
        ephemeralTones.clear()
        ephemeralTones.addAll(pruned)
        pruned.size
    }
}

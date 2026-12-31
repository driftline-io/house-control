package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AreaFusionSpec
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.PresenceFusionConfig
import com.houseconsole.app.core.ScannerNodeSpec
import com.houseconsole.app.core.TrackedPersonDeviceSpec
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaLatterClient
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.core.ha.CorePresenceFusion
import com.houseconsole.core.ha.HouseControlLatterProtocol
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val FUSION_MODES = listOf(
    "weighted" to "Weighted",
    "any_or" to "Any / OR",
    "ble_only" to "BLE only",
    "ble_and_sensor" to "BLE + Sensor",
    "sensor_only" to "Sensor only",
)
private val THRESHOLD_PCT_OPTIONS = listOf(30, 50, 70, 85)
private val DWELL_SEC_OPTIONS = listOf(3, 8, 15, 30, 60)

/**
 * UI panel for occupancy fusion & follow-me handoff:
 * - Whole-home BLE occupancy fusion (weighted / any_or / ble_only / ble_and_sensor / sensor_only)
 * - Cross-floor 6 dB penalty, per-scanner antenna trim (+/-25 dB), multi-spot area markers (N/6)
 * - Per-person carry-priority arbitration (Unplugged Wearable > Phone > Handheld > Tag > Docked)
 * - Dwell-gated Follow-Me Music Assistant Audio Handoff (3–60s)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PresenceFusionCard(
    fusionConfig: PresenceFusionConfig,
    areas: List<AreaSummary>,
    entities: Map<String, Entity>,
    areaOf: Map<String, String>,
    ha: HaSocket?,
    onSaveConfig: (PresenceFusionConfig) -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    val brainState by (ha?.haBrainState?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) })
    val presenceState = brainState?.presenceState

    var selectedAreaId by remember(areas) { mutableStateOf(areas.firstOrNull()?.area?.id.orEmpty()) }
    var newDeviceId by remember { mutableStateOf("") }
    var newIrk by remember { mutableStateOf("") }
    var newDeviceKind by remember { mutableStateOf(CorePresenceFusion.CarryDeviceKind.UNPLUGGED_PHONE.wireName) }
    var selectedPersonId by remember(entities) {
        mutableStateOf(EntityResolver.people(entities).firstOrNull()?.id.orEmpty())
    }
    var newScannerId by remember { mutableStateOf("") }
    var advancedScannerOpen by remember { mutableStateOf(false) }
    var syncMsg by remember { mutableStateOf<String?>(null) }

    val people = remember(entities) { EntityResolver.people(entities) }

    fun pushToHaBrain(next: PresenceFusionConfig) {
        onSaveConfig(next)
        if (ha != null) {
            scope.launch {
                val ok = HaLatterClient.syncPresenceConfig(ha, next)
                syncMsg = if (ok) "Synced BLE fusion rules to Home Assistant." else "Saved locally (open HA integration as admin to push)."
            }
        }
    }

    WcCard(padding = 20.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("ROOM PRESENCE & FOLLOW-ME AUDIO", style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.1.sp), color = t.inkMuted)
                Spacer(Modifier.height(2.dp))
                Text(
                    "Knows which room you're in and moves music along with you",
                    style = WcType.bodySm,
                    color = t.inkDim,
                )
            }
            PlainExplainerButton("Room Presence & Follow-Me Audio", "Combines room motion sensors and optional Bluetooth trackers so the house knows which room is occupied.")
            Switch(
                checked = fusionConfig.enabled,
                onCheckedChange = { on -> pushToHaBrain(fusionConfig.copy(enabled = on)) },
            )
        }

        // Live HA Brain Presence summary
        if (presenceState != null && (presenceState.areas.isNotEmpty() || presenceState.people.isNotEmpty())) {
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(t.accent.copy(alpha = 0.08f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                presenceState.people.values.take(6).forEach { p ->
                    val kindLabel = p.carryKind.replace('_', ' ')
                    Text(
                        "${p.personName}: ${p.areaName.ifBlank { p.areaId }} (${p.confidencePct}% · $kindLabel)",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                        color = t.ink,
                    )
                }
                presenceState.areas.values.filter { it.occupied }.take(4).forEach { a ->
                    Text(
                        "Occupied · ${a.areaName} (${a.confidencePct}% via ${a.mode})",
                        style = WcType.bodySm.copy(fontSize = 11.sp),
                        color = t.accent,
                    )
                }
            }
        }

        if (fusionConfig.enabled) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Cross-floor 6.0 dB penalty", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                    Text("Suppresses bleed from proxies on other floors", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                }
                Switch(
                    checked = fusionConfig.crossFloorPenaltyDb >= 5.0,
                    onCheckedChange = { on -> pushToHaBrain(fusionConfig.copy(crossFloorPenaltyDb = if (on) 6.0 else 0.0)) },
                )
            }

            // Area mode + confidence + spots
            if (areas.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text("AREA OCCUPANCY RULE", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    areas.take(10).forEach { a ->
                        SettingPill(a.area.name, selectedAreaId == a.area.id) { selectedAreaId = a.area.id }
                    }
                }
                val activeArea = areas.firstOrNull { it.area.id == selectedAreaId } ?: areas.first()
                val curSpec = fusionConfig.areas.firstOrNull { it.areaId == activeArea.area.id }
                    ?: AreaFusionSpec(
                        areaId = activeArea.area.id,
                        areaName = activeArea.area.name,
                        floor = activeArea.area.floorLevel,
                        sensorEntityIds = entities.values
                            .filter { e ->
                                areaOf[e.id] == activeArea.area.id &&
                                    e.domain == "binary_sensor" &&
                                    !e.id.startsWith("binary_sensor.house_control_") &&
                                    e.str("device_class")?.lowercase() in setOf("occupancy", "presence", "motion", "moving", "door", "opening")
                            }
                            .map { it.id }
                            .take(8),
                    )

                fun updateAreaSpec(updated: AreaFusionSpec) {
                    val nextAreas = fusionConfig.areas.filterNot { it.areaId == updated.areaId } + updated
                    pushToHaBrain(fusionConfig.copy(areas = nextAreas))
                }

                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FUSION_MODES.forEach { (id, lbl) ->
                        SettingPill(lbl, curSpec.mode == id) { updateAreaSpec(curSpec.copy(mode = id)) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    THRESHOLD_PCT_OPTIONS.forEach { pct ->
                        SettingPill("${pct}% conf", curSpec.thresholdPct == pct) { updateAreaSpec(curSpec.copy(thresholdPct = pct)) }
                    }
                    Text(
                        "Spots: ${curSpec.spots.size}/6 · Sensors: ${curSpec.sensorEntityIds.size}",
                        style = WcType.bodySm.copy(fontSize = 11.sp),
                        color = t.inkDim,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }

            // Per-scanner antenna trim & IRK (advanced installer controls)
            Spacer(Modifier.height(10.dp))
            Text(
                if (advancedScannerOpen) "Hide advanced scanner setup" else "Advanced scanner setup (trim & IRK)",
                style = WcType.label.copy(fontWeight = FontWeight.SemiBold),
                color = t.inkMuted,
                modifier = Modifier.clickable { advancedScannerOpen = !advancedScannerOpen }.padding(vertical = 4.dp),
            )
            if (advancedScannerOpen) {
            Spacer(Modifier.height(8.dp))
            Text("SCANNER ANTENNA TRIM (-25..+25 dB)", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = newScannerId,
                    onValueChange = { newScannerId = it },
                    placeholder = { Text("Scanner proxy ID (e.g. hall_proxy)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                SettingPill("Add", newScannerId.isNotBlank()) {
                    val clean = newScannerId.trim()
                    if (clean.isNotEmpty() && fusionConfig.scanners.none { it.scannerId == clean }) {
                        pushToHaBrain(
                            fusionConfig.copy(
                                scanners = fusionConfig.scanners + ScannerNodeSpec(clean, areaId = selectedAreaId),
                            ),
                        )
                        newScannerId = ""
                    }
                }
            }
            fusionConfig.scanners.forEach { sc ->
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(t.sunken)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(sc.scannerId, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    SettingPill("-3 dB", false) {
                        val next = fusionConfig.scanners.map { if (it.scannerId == sc.scannerId) it.copy(antennaTrimDb = (it.antennaTrimDb - 3.0).coerceIn(-25.0, 25.0)) else it }
                        pushToHaBrain(fusionConfig.copy(scanners = next))
                    }
                    Spacer(Modifier.width(4.dp))
                    Text("${sc.antennaTrimDb.roundToInt()} dB", style = WcType.bodySm, color = t.inkMuted)
                    Spacer(Modifier.width(4.dp))
                    SettingPill("+3 dB", false) {
                        val next = fusionConfig.scanners.map { if (it.scannerId == sc.scannerId) it.copy(antennaTrimDb = (it.antennaTrimDb + 3.0).coerceIn(-25.0, 25.0)) else it }
                        pushToHaBrain(fusionConfig.copy(scanners = next))
                    }
                }
            }

            // Carry-priority tracked devices
            Spacer(Modifier.height(12.dp))
            Text("CARRY PRIORITY DEVICES (WATCH > PHONE > TAG)", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
            Spacer(Modifier.height(6.dp))
            if (people.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    people.take(6).forEach { p ->
                        SettingPill(p.name.substringBefore(' '), selectedPersonId == p.id) { selectedPersonId = p.id }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "unplugged_wearable" to "Watch",
                    "unplugged_phone" to "Phone",
                    "unplugged_handheld" to "Handheld",
                    "ble_tag" to "BLE Tag",
                    "docked_or_charging" to "Docked",
                ).forEach { (kind, lbl) ->
                    SettingPill(lbl, newDeviceKind == kind) { newDeviceKind = kind }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newDeviceId,
                    onValueChange = { newDeviceId = it },
                    placeholder = { Text("sensor.*_ble_transmitter or label") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = newIrk,
                    onValueChange = { newIrk = it },
                    placeholder = { Text("Optional IRK") },
                    singleLine = true,
                    modifier = Modifier.weight(0.8f),
                )
                SettingPill("Add", newDeviceId.isNotBlank() && selectedPersonId.isNotBlank()) {
                    val pname = people.firstOrNull { it.id == selectedPersonId }?.name ?: selectedPersonId
                    val spec = TrackedPersonDeviceSpec(
                        deviceId = newDeviceId.trim().lowercase(),
                        personId = selectedPersonId,
                        personName = pname,
                        deviceKind = newDeviceKind,
                        irk = CorePresenceFusion.normalizeIrk(newIrk).orEmpty(),
                    )
                    pushToHaBrain(fusionConfig.copy(devices = fusionConfig.devices + spec))
                    newDeviceId = ""
                    newIrk = ""
                }
            }
            }

            // Follow-Me Media Area Handoff
            Spacer(Modifier.height(14.dp))
            val fm = fusionConfig.followMeAudio
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Follow-Me Media Handoff", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                    Text(
                        "Moves playing Music Assistant / speaker queue into your room after dwell",
                        style = WcType.bodySm.copy(fontSize = 11.sp),
                        color = t.inkMuted,
                    )
                }
                Switch(
                    checked = fm.enabled,
                    onCheckedChange = { on -> pushToHaBrain(fusionConfig.copy(followMeAudio = fm.copy(enabled = on))) },
                )
            }
            if (fm.enabled) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DWELL_SEC_OPTIONS.forEach { sec ->
                        SettingPill("Dwell ${sec}s", fm.dwellSec == sec) {
                            pushToHaBrain(fusionConfig.copy(followMeAudio = fm.copy(dwellSec = sec)))
                        }
                    }
                    SettingPill("MA queue", fm.preferMusicAssistantTransfer) {
                        pushToHaBrain(fusionConfig.copy(followMeAudio = fm.copy(preferMusicAssistantTransfer = !fm.preferMusicAssistantTransfer)))
                    }
                    SettingPill("Skip empty", fm.skipUnoccupiedAreas) {
                        pushToHaBrain(fusionConfig.copy(followMeAudio = fm.copy(skipUnoccupiedAreas = !fm.skipUnoccupiedAreas)))
                    }
                }
            }
        }
        syncMsg?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.accent)
        }
    }
}

/** Resolves `person.<id>` and `occupied_areas` smart room speakers while keeping UI/host files compact. */
internal object IntercomSmartTargetResolver {
    fun resolveIntercomSpeakers(
        target: IntercomTarget,
        appConfig: com.houseconsole.app.core.AppConfig,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
        platformOf: Map<String, String>,
        deviceOf: Map<String, HaSocket.Device>,
        occSpeakerIds: List<String>,
        allSpeakers: List<String>,
        presenceState: HouseControlLatterProtocol.PresenceStateSnapshot?,
        mutedAreas: Set<String>,
    ): List<String> {
        val base: List<String> = when {
            target.speakerIds.isNotEmpty() -> target.speakerIds.distinct()
            target.isOccupied -> occSpeakerIds.ifEmpty { allSpeakers }
            target.isAll -> allSpeakers
            target.isDeviceOnly -> emptyList()
            target.personIds.isNotEmpty() -> {
                if (!target.speakInPersonRoom) emptyList()
                else resolvePersonRoomSpeakers(entities, appConfig, areaOf, platformOf, deviceOf, presenceState, target.personIds, mutedAreas)
            }
            target.id.startsWith("media_player.") -> listOf(target.id)
            else -> emptyList()
        }
        return if (mutedAreas.isEmpty()) base else base.filterNot { areaOf[it] in mutedAreas }
    }

    fun resolvePersonRoomSpeakers(
        entities: Map<String, Entity>,
        appConfig: com.houseconsole.app.core.AppConfig,
        areaOf: Map<String, String>,
        platformOf: Map<String, String>,
        deviceOf: Map<String, HaSocket.Device>,
        presenceState: HouseControlLatterProtocol.PresenceStateSnapshot?,
        personIds: List<String>,
        mutedAreaIds: Set<String>,
    ): List<String> {
        val allSpeakers = EntityResolver.intercomSpeakers(appConfig, entities, platformOf, deviceOf, areaOf, includeGroups = false)
        val byArea = allSpeakers.groupBy { areaOf[it.id].orEmpty() }.mapValues { (_, list) -> list.map { it.id } }
        val personAreas = LinkedHashMap<String, String>()
        for (pid in personIds) {
            val fromBrain = presenceState?.people?.get(pid)?.areaId?.takeIf { it.isNotBlank() }
            val fromPersonAttr = entities[pid]?.str("area")?.takeIf { it.isNotBlank() }
            val areaId = fromBrain ?: fromPersonAttr ?: areaOf[pid]
            if (!areaId.isNullOrBlank()) personAreas[pid] = areaId
        }
        return CorePresenceFusion.resolveSmartPersonAndOccupiedTargets(
            personAreas = personAreas,
            occupiedAreaIds = emptySet(),
            speakersByArea = byArea,
            targetPersonIds = personIds,
            includeOccupiedAreas = false,
            mutedAreaIds = mutedAreaIds,
        ).speakerIds
    }
}

@Composable
internal fun TargetChipPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    activeColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) activeColor else t.sunken)
            .border(1.dp, if (active) activeColor else t.border, RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(
            icon,
            null,
            tint = if (active) Color.White else t.inkMuted,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
            color = if (active) Color.White else t.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

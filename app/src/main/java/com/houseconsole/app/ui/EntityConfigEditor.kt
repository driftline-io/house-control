package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.EntityAutoDetector
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.EvConfig
import com.houseconsole.app.ha.Entity

private enum class ConfigCategory(val label: String) {
    Energy("Energy & Solar"),
    Ev("EV / Vehicle"),
    Pool("Pool"),
    Appliances("Appliances"),
    Weather("Weather & AQI"),
    Security("Security & Helpers"),
}

private sealed interface ConfigField {
    val label: String
    val hint: String

    data class SingleEntity(
        override val label: String,
        override val hint: String,
        val domains: Set<String>,
        val deviceClass: String? = null,
        val keywords: List<String> = emptyList(),
        val get: (EntityConfig) -> String,
        val set: (EntityConfig, String) -> EntityConfig,
    ) : ConfigField

    data class MultiEntity(
        override val label: String,
        override val hint: String,
        val domains: Set<String>,
        val get: (EntityConfig) -> List<String>,
        val set: (EntityConfig, List<String>) -> EntityConfig,
    ) : ConfigField

    data class TextValue(
        override val label: String,
        override val hint: String,
        val get: (EntityConfig) -> String,
        val set: (EntityConfig, String) -> EntityConfig,
    ) : ConfigField
}

private fun evListOf(cfg: EntityConfig): List<EvConfig> =
    cfg.evs.ifEmpty { cfg.resolvedEvs().ifEmpty { listOf(EvConfig()) } }

private fun updateEvAt(cfg: EntityConfig, index: Int, transform: (EvConfig) -> EvConfig): EntityConfig {
    val list = evListOf(cfg).toMutableList()
    while (list.size <= index) list.add(EvConfig())
    list[index] = transform(list[index])
    return cfg.withEvs(list)
}

private fun fieldsFor(category: ConfigCategory, evIndex: Int = 0): List<ConfigField> = when (category) {
    ConfigCategory.Energy -> listOf(
        ConfigField.SingleEntity("Solar PV Power", "Live solar generation (W / kW)", setOf("sensor"), "power", listOf("pv", "solar"), { it.pvPower }, { c, v -> c.copy(pvPower = v) }),
        ConfigField.SingleEntity("PV String 1 Power", "Optional MPPT / string 1 power", setOf("sensor"), "power", listOf("pv1", "mppt1"), { it.pv1Power }, { c, v -> c.copy(pv1Power = v) }),
        ConfigField.SingleEntity("PV String 2 Power", "Optional MPPT / string 2 power", setOf("sensor"), "power", listOf("pv2", "mppt2"), { it.pv2Power }, { c, v -> c.copy(pv2Power = v) }),
        ConfigField.SingleEntity("Home Load Power", "Live household consumption", setOf("sensor"), "power", listOf("load", "consumption"), { it.loadPower }, { c, v -> c.copy(loadPower = v) }),
        ConfigField.SingleEntity("Battery Power", "Charging / discharging power", setOf("sensor"), "power", listOf("battery", "powerwall"), { it.batteryPower }, { c, v -> c.copy(batteryPower = v) }),
        ConfigField.SingleEntity("Grid Import Power", "Power imported from grid", setOf("sensor"), "power", listOf("import", "grid"), { it.gridImportPower }, { c, v -> c.copy(gridImportPower = v) }),
        ConfigField.SingleEntity("Grid Export Power", "Power exported to grid", setOf("sensor"), "power", listOf("export", "grid"), { it.gridExportPower }, { c, v -> c.copy(gridExportPower = v) }),
        ConfigField.SingleEntity("Battery Level (SoC)", "Home battery percentage", setOf("sensor"), "battery", listOf("battery", "soc"), { it.batterySoc }, { c, v -> c.copy(batterySoc = v) }),
        ConfigField.SingleEntity("Battery Capacity", "Optional total kWh capacity", setOf("sensor"), null, listOf("capacity"), { it.batteryCapacity }, { c, v -> c.copy(batteryCapacity = v) }),
        ConfigField.SingleEntity("Battery Health (SOH)", "Optional battery state of health", setOf("sensor"), null, listOf("soh", "health"), { it.batterySoh }, { c, v -> c.copy(batterySoh = v) }),
        ConfigField.SingleEntity("Battery Temperature", "Optional battery temp sensor", setOf("sensor"), "temperature", listOf("battery"), { it.batteryTemp }, { c, v -> c.copy(batteryTemp = v) }),
        ConfigField.SingleEntity("Daily Solar Generation", "Today's solar kWh", setOf("sensor"), "energy", listOf("daily", "pv", "solar"), { it.dailyPv }, { c, v -> c.copy(dailyPv = v) }),
        ConfigField.SingleEntity("Daily Grid Import", "Today's imported kWh", setOf("sensor"), "energy", listOf("daily", "import"), { it.dailyGridImport }, { c, v -> c.copy(dailyGridImport = v) }),
        ConfigField.SingleEntity("Daily Grid Export", "Today's exported kWh", setOf("sensor"), "energy", listOf("daily", "export"), { it.dailyGridExport }, { c, v -> c.copy(dailyGridExport = v) }),
        ConfigField.SingleEntity("Daily Battery Charge", "Today's charged kWh", setOf("sensor"), "energy", listOf("daily", "charge"), { it.dailyBatteryCharge }, { c, v -> c.copy(dailyBatteryCharge = v) }),
        ConfigField.SingleEntity("Daily Battery Discharge", "Today's discharged kWh", setOf("sensor"), "energy", listOf("daily", "discharge"), { it.dailyBatteryDischarge }, { c, v -> c.copy(dailyBatteryDischarge = v) }),
        ConfigField.SingleEntity("Daily Home Load", "Today's consumption kWh", setOf("sensor"), "energy", listOf("daily", "load", "consumption"), { it.dailyLoad }, { c, v -> c.copy(dailyLoad = v) }),
        ConfigField.SingleEntity("Solar Forecast Today", "Solcast / forecast today kWh", setOf("sensor"), "energy", listOf("forecast", "today", "solcast"), { it.forecastToday }, { c, v -> c.copy(forecastToday = v) }),
        ConfigField.SingleEntity("Solar Forecast Remaining", "Forecast remaining today", setOf("sensor"), "energy", listOf("remaining", "solcast"), { it.forecastRemaining }, { c, v -> c.copy(forecastRemaining = v) }),
        ConfigField.SingleEntity("Solar Forecast Tomorrow", "Forecast tomorrow kWh", setOf("sensor"), "energy", listOf("tomorrow", "solcast"), { it.forecastTomorrow }, { c, v -> c.copy(forecastTomorrow = v) }),
        ConfigField.SingleEntity("Solar Forecast Power Now", "Expected solar power now", setOf("sensor"), "power", listOf("power_now", "solcast"), { it.forecastNow }, { c, v -> c.copy(forecastNow = v) }),
        ConfigField.SingleEntity("Forecast Current Hour", "Forecast kWh this hour", setOf("sensor"), "energy", listOf("current_hour"), { it.forecastCurrentHour }, { c, v -> c.copy(forecastCurrentHour = v) }),
        ConfigField.SingleEntity("Forecast Next Hour", "Forecast kWh next hour", setOf("sensor"), "energy", listOf("next_hour"), { it.forecastNextHour }, { c, v -> c.copy(forecastNextHour = v) }),
    )

    ConfigCategory.Ev -> listOf(
        ConfigField.TextValue("Vehicle Display Name", "Label shown on the Cars tab & EV card (e.g. Family EV)", { evListOf(it).getOrNull(evIndex)?.name.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(name = v) } }),
        ConfigField.TextValue("Vehicle Model / Subtitle (optional)", "Model or trim label shown under the name (e.g. Model Y)", { evListOf(it).getOrNull(evIndex)?.subtitle.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(subtitle = v) } }),
        ConfigField.TextValue("Vehicle Photo URL (Parked)", "Default / parked photo: HA /local/..., media-source://..., or https://", { evListOf(it).getOrNull(evIndex)?.imageUrl.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(imageUrl = v) } }),
        ConfigField.TextValue("Driving Photo URL (optional)", "Shown automatically while driving (falls back to parked photo)", { evListOf(it).getOrNull(evIndex)?.drivingImageUrl.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(drivingImageUrl = v) } }),
        ConfigField.TextValue("Charging Photo URL (optional)", "Shown automatically while charging (falls back to parked photo)", { evListOf(it).getOrNull(evIndex)?.chargingImageUrl.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(chargingImageUrl = v) } }),
        ConfigField.TextValue("Top-Down Photo URL (optional)", "Overhead bird's-eye image shown in Doors, Windows & Tires", { evListOf(it).getOrNull(evIndex)?.topDownImageUrl.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(topDownImageUrl = v) } }),
        ConfigField.TextValue("Entity Prefix (optional)", "Prefix used to auto-discover doors, tires, climate & controls", { evListOf(it).getOrNull(evIndex)?.prefix.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(prefix = v) } }),
        ConfigField.SingleEntity("Battery Level", "EV battery percentage sensor", setOf("sensor"), "battery", listOf("battery", "ev", "car"), { evListOf(it).getOrNull(evIndex)?.batteryLevel.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(batteryLevel = v) } }),
        ConfigField.SingleEntity("Range", "Estimated driving range", setOf("sensor"), null, listOf("range"), { evListOf(it).getOrNull(evIndex)?.range.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(range = v) } }),
        ConfigField.SingleEntity("Charging Status", "Charging sensor or binary sensor", setOf("binary_sensor", "sensor"), null, listOf("charg"), { evListOf(it).getOrNull(evIndex)?.charging.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(charging = v) } }),
        ConfigField.SingleEntity("Charger Power", "Live charging power", setOf("sensor"), "power", listOf("charg", "power"), { evListOf(it).getOrNull(evIndex)?.power.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(power = v) } }),
        ConfigField.SingleEntity("Plug / Cable Connected", "Charge cable binary sensor", setOf("binary_sensor"), null, listOf("plug", "cable"), { evListOf(it).getOrNull(evIndex)?.cable.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(cable = v) } }),
        ConfigField.SingleEntity("Location Tracker", "Vehicle GPS device_tracker", setOf("device_tracker"), null, listOf("location", "tracker"), { evListOf(it).getOrNull(evIndex)?.location.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(location = v) } }),
        ConfigField.SingleEntity("Door Lock", "Vehicle lock entity", setOf("lock"), null, listOf("lock"), { evListOf(it).getOrNull(evIndex)?.lock.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(lock = v) } }),
        ConfigField.SingleEntity("Cabin Temperature", "Interior temperature sensor", setOf("sensor"), "temperature", listOf("inside", "cabin", "temp"), { evListOf(it).getOrNull(evIndex)?.insideTemp.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(insideTemp = v) } }),
        ConfigField.SingleEntity("Vehicle Climate", "EV climate / preconditioning entity", setOf("climate"), null, listOf("climate"), { evListOf(it).getOrNull(evIndex)?.climate.orEmpty() }, { c, v -> updateEvAt(c, evIndex) { it.copy(climate = v) } }),
    )

    ConfigCategory.Pool -> listOf(
        ConfigField.SingleEntity("Pool Heater", "Pool climate entity", setOf("climate"), null, listOf("pool", "heat"), { it.poolHeater }, { c, v -> c.copy(poolHeater = v) }),
        ConfigField.SingleEntity("Water Temperature", "Pool water temp sensor", setOf("sensor"), "temperature", listOf("pool", "water"), { it.poolWaterTemp }, { c, v -> c.copy(poolWaterTemp = v) }),
        ConfigField.SingleEntity("Pool Pump", "Pump switch", setOf("switch", "input_boolean"), null, listOf("pump", "pool"), { it.poolPump }, { c, v -> c.copy(poolPump = v) }),
        ConfigField.SingleEntity("Pool Lights", "Pool light or switch", setOf("light", "switch"), null, listOf("pool", "light"), { it.poolLights }, { c, v -> c.copy(poolLights = v) }),
        ConfigField.SingleEntity("Spa Jets", "Jets switch", setOf("switch"), null, listOf("jet"), { it.poolJets }, { c, v -> c.copy(poolJets = v) }),
        ConfigField.SingleEntity("Spa Bubbles / Blower", "Bubbles switch", setOf("switch"), null, listOf("bubble", "blower"), { it.poolBubbles }, { c, v -> c.copy(poolBubbles = v) }),
        ConfigField.SingleEntity("pH Sensor", "Pool water pH reading", setOf("sensor"), null, listOf("ph"), { it.poolPh }, { c, v -> c.copy(poolPh = v) }),
        ConfigField.SingleEntity("pH Setpoint", "Target pH number/sensor", setOf("number", "sensor"), null, listOf("ph", "setpoint"), { it.poolPhSetpoint }, { c, v -> c.copy(poolPhSetpoint = v) }),
        ConfigField.SingleEntity("ORP Sensor", "Pool sanitizer ORP reading", setOf("sensor"), null, listOf("orp"), { it.poolOrp }, { c, v -> c.copy(poolOrp = v) }),
        ConfigField.SingleEntity("Chlorinator", "Chlorinator switch or sensor", setOf("switch", "sensor"), null, listOf("chlor"), { it.poolChlorinator }, { c, v -> c.copy(poolChlorinator = v) }),
        ConfigField.SingleEntity("Pool Vacuum / Robot", "Pool cleaner vacuum or switch", setOf("vacuum", "switch"), null, listOf("pool", "robot", "vac"), { it.poolVacuum }, { c, v -> c.copy(poolVacuum = v) }),
    )

    ConfigCategory.Appliances -> listOf(
        ConfigField.SingleEntity("Coffee Machine Power", "Main coffee machine switch", setOf("switch"), null, listOf("coffee", "espresso"), { it.coffeeSwitch }, { c, v -> c.copy(coffeeSwitch = v) }),
        ConfigField.SingleEntity("Coffee Steam Boiler", "Steam boiler switch", setOf("switch"), null, listOf("steam"), { it.coffeeSteamBoiler }, { c, v -> c.copy(coffeeSteamBoiler = v) }),
        ConfigField.SingleEntity("Coffee Brewing Active", "Brewing binary sensor", setOf("binary_sensor"), null, listOf("brew"), { it.coffeeBrewing }, { c, v -> c.copy(coffeeBrewing = v) }),
        ConfigField.SingleEntity("Coffee Water Tank Empty", "Tank empty alert sensor", setOf("binary_sensor"), null, listOf("tank"), { it.coffeeTankEmpty }, { c, v -> c.copy(coffeeTankEmpty = v) }),
        ConfigField.SingleEntity("Coffee Backflush Active", "Backflush status sensor", setOf("binary_sensor"), null, listOf("backflush"), { it.coffeeBackflush }, { c, v -> c.copy(coffeeBackflush = v) }),
        ConfigField.SingleEntity("Coffee Target Temp", "Boiler target temperature", setOf("number", "sensor"), null, listOf("coffee", "temp"), { it.coffeeTargetTemp }, { c, v -> c.copy(coffeeTargetTemp = v) }),
        ConfigField.SingleEntity("Coffee Start Backflush", "Backflush button", setOf("button"), null, listOf("backflush"), { it.coffeeStartBackflush }, { c, v -> c.copy(coffeeStartBackflush = v) }),
        ConfigField.SingleEntity("Washer Power Switch", "Washing machine switch", setOf("switch"), null, listOf("washer", "washing"), { it.washerSwitch }, { c, v -> c.copy(washerSwitch = v) }),
        ConfigField.SingleEntity("Washer Power (W)", "Washing machine power sensor", setOf("sensor"), "power", listOf("washer", "washing"), { it.washerPower }, { c, v -> c.copy(washerPower = v) }),
        ConfigField.SingleEntity("Washer Status", "Washer status / state sensor", setOf("sensor"), null, listOf("washer", "status"), { it.washerStatus }, { c, v -> c.copy(washerStatus = v) }),
        ConfigField.SingleEntity("Washer Phase", "Current wash phase", setOf("sensor"), null, listOf("washer", "phase"), { it.washerPhase }, { c, v -> c.copy(washerPhase = v) }),
        ConfigField.SingleEntity("Washer Program", "Selected wash program", setOf("sensor"), null, listOf("washer", "program"), { it.washerProgram }, { c, v -> c.copy(washerProgram = v) }),
        ConfigField.SingleEntity("Washer Remaining Time", "Time remaining sensor", setOf("sensor"), null, listOf("washer", "remaining"), { it.washerRemaining }, { c, v -> c.copy(washerRemaining = v) }),
        ConfigField.SingleEntity("Dryer Running", "Dryer running helper or binary sensor", setOf("input_boolean", "binary_sensor"), null, listOf("dryer"), { it.dryerRunning }, { c, v -> c.copy(dryerRunning = v) }),
        ConfigField.SingleEntity("Dryer Power (W)", "Dryer smart-plug power sensor", setOf("sensor"), "power", listOf("dryer"), { it.dryerPower }, { c, v -> c.copy(dryerPower = v) }),
        ConfigField.SingleEntity("Dryer Status", "Dryer state sensor", setOf("sensor"), null, listOf("dryer"), { it.dryerStatus }, { c, v -> c.copy(dryerStatus = v) }),
        ConfigField.SingleEntity("Dishwasher State", "Dishwasher operation state", setOf("sensor"), null, listOf("dishwasher"), { it.dishwasherState }, { c, v -> c.copy(dishwasherState = v) }),
        ConfigField.SingleEntity("Dishwasher Power (W)", "Dishwasher power sensor", setOf("sensor"), "power", listOf("dishwasher"), { it.dishwasherPower }, { c, v -> c.copy(dishwasherPower = v) }),
        ConfigField.SingleEntity("Dishwasher Finish Time", "Dishwasher finish / remaining time", setOf("sensor"), null, listOf("dishwasher", "finish"), { it.dishwasherFinishTime }, { c, v -> c.copy(dishwasherFinishTime = v) }),
        ConfigField.SingleEntity("Dishwasher Door", "Dishwasher door binary sensor", setOf("binary_sensor"), null, listOf("dishwasher", "door"), { it.dishwasherDoor }, { c, v -> c.copy(dishwasherDoor = v) }),
    )

    ConfigCategory.Weather -> listOf(
        ConfigField.SingleEntity("Primary Weather", "Auto-discovered if blank", setOf("weather"), null, listOf("weather"), { it.weatherEntity }, { c, v -> c.copy(weatherEntity = v) }),
        ConfigField.SingleEntity("Air Quality Index (AQI)", "Primary AQI sensor", setOf("sensor"), "aqi", listOf("aqi"), { it.aqiEntity }, { c, v -> c.copy(aqiEntity = v) }),
        ConfigField.SingleEntity("PM2.5 Sensor", "Particulate matter PM2.5", setOf("sensor"), "pm25", listOf("pm25", "pm2_5"), { it.pm25Entity }, { c, v -> c.copy(pm25Entity = v) }),
        ConfigField.SingleEntity("UV Index", "Current or max UV index", setOf("sensor"), null, listOf("uv"), { it.uvEntity }, { c, v -> c.copy(uvEntity = v) }),
    )

    ConfigCategory.Security -> listOf(
        ConfigField.SingleEntity("Doorbell Camera", "Camera opened on doorbell alert", setOf("camera"), null, listOf("doorbell", "front"), { it.doorbellCamera }, { c, v -> c.copy(doorbellCamera = v) }),
        ConfigField.SingleEntity("Doorbell Speaker", "Speaker for doorbell quick-replies & voice notes", setOf("media_player"), null, listOf("doorbell", "porch", "entry", "front"), { it.doorbellSpeaker }, { c, v -> c.copy(doorbellSpeaker = v) }),
        ConfigField.SingleEntity("Doorbell Reply Script", "Optional HA script accepting `message` for doorbell replies", setOf("script"), null, listOf("doorbell", "reply", "announce"), { it.doorbellReplyScript }, { c, v -> c.copy(doorbellReplyScript = v) }),
        ConfigField.SingleEntity("Doorbell / Porch Light", "Quick-toggle light shown in doorbell popup", setOf("light"), null, listOf("porch", "front", "entry"), { it.doorbellLight }, { c, v -> c.copy(doorbellLight = v) }),
        ConfigField.SingleEntity("Broadcast Script", "TTS announce script on Overview", setOf("script"), null, listOf("broadcast", "announce"), { it.broadcastScript }, { c, v -> c.copy(broadcastScript = v) }),
        ConfigField.SingleEntity("Parking Watch Helper", "Optional parking watch toggle", setOf("input_boolean", "switch"), null, listOf("park"), { it.parkingWatch }, { c, v -> c.copy(parkingWatch = v) }),
        ConfigField.SingleEntity("Greeting Sensor", "Optional custom greeting text sensor", setOf("sensor", "input_text"), null, listOf("greet"), { it.greetingSensor }, { c, v -> c.copy(greetingSensor = v) }),
        ConfigField.SingleEntity("Vacation / Holiday Mode", "Auto-detected from HA vacation/holiday helpers; pick to override", setOf("input_boolean", "binary_sensor", "input_select", "select"), null, listOf("vacation", "holiday", "away", "mode"), { it.vacationModeEntity }, { c, v -> c.copy(vacationModeEntity = v) }),
        ConfigField.MultiEntity("Rain Protection Covers", "Covers closed automatically by rain rules", setOf("cover"), { it.rainCovers }, { c, v -> c.copy(rainCovers = v) }),
        ConfigField.MultiEntity("Precondition Climates", "AC units used for weather preconditioning", setOf("climate"), { it.preconditionClimates }, { c, v -> c.copy(preconditionClimates = v) }),
        ConfigField.MultiEntity("Excluded Entities", "Entities hidden from the console UI", emptySet(), { it.excludedEntities }, { c, v -> c.copy(excludedEntities = v) }),
    )
}

private fun mappedCount(category: ConfigCategory, cfg: EntityConfig): Int =
    if (category == ConfigCategory.Ev) {
        cfg.resolvedEvs().size
    } else {
        fieldsFor(category).count { f ->
            when (f) {
                is ConfigField.SingleEntity -> f.get(cfg).isNotBlank()
                is ConfigField.MultiEntity -> f.get(cfg).isNotEmpty()
                is ConfigField.TextValue -> f.get(cfg).isNotBlank()
            }
        }
    }

private fun liveValueLabel(e: Entity): String {
    val unit = e.str("unit_of_measurement").orEmpty()
    return if (unit.isNotBlank()) "${e.state} $unit" else e.state
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntityConfigEditorDialog(
    initial: EntityConfig,
    entities: Map<String, Entity>,
    areaOf: Map<String, String> = emptyMap(),
    onSave: (EntityConfig) -> Unit,
    onOpenRawJson: () -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var draft by remember(initial) { mutableStateOf(initial.withEvs(initial.resolvedEvs())) }
    var activeCategory by remember { mutableStateOf(ConfigCategory.Energy) }
    var selectedEvIdx by remember { mutableStateOf(0) }
    var banner by remember { mutableStateOf<String?>(null) }
    var pickingSingle by remember { mutableStateOf<ConfigField.SingleEntity?>(null) }
    var pickingMulti by remember { mutableStateOf<ConfigField.MultiEntity?>(null) }

    val totalMapped = remember(draft) { ConfigCategory.entries.sumOf { mappedCount(it, draft) } }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(t.canvas)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Top bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(t.surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(20.dp)) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Configure Entities", style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("$totalMapped mapped · auto-syncs to household on save", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                SetupDoctorIconAndModal(config = draft, entities = entities, areaOf = areaOf, onApplyConfig = { draft = it; banner = "Applied setup fix · tap Save to keep changes." })
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(44.dp).clip(CircleShape).background(t.sunken).clickable { onClose(); onOpenRawJson() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Code, "Advanced JSON", tint = t.ink, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.accent)
                        .clickable { onSave(draft.withEvs(draft.resolvedEvs())) }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Check, null, tint = t.onAccent, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.onAccent, maxLines = 1, softWrap = false)
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(t.border))

            // Auto-detect bar + Category pills
            Column(Modifier.fillMaxWidth().background(t.surface).padding(top = 10.dp, bottom = 12.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.accent.copy(alpha = 0.14f))
                            .border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(50))
                            .clickable {
                                val res = EntityAutoDetector.detect(draft, entities)
                                draft = res.config
                                banner = if (res.filledCount > 0) {
                                    "Auto-detected ${res.filledCount} entities — review and tap Save."
                                } else {
                                    "No additional matching entities found for blank slots."
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.AutoAwesome, null, tint = t.accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Auto-Detect from HA", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
                    }
                    if (!banner.isNullOrBlank()) {
                        Spacer(Modifier.width(12.dp))
                        Text(banner!!, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ConfigCategory.entries.forEach { cat ->
                        val active = cat == activeCategory
                        val count = mappedCount(cat, draft)
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) t.accent else t.sunken)
                                .clickable { activeCategory = cat }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (count > 0) "${cat.label} ($count)" else cat.label,
                                style = WcType.bodySm.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
                                color = if (active) t.onAccent else t.ink,
                            )
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(t.border))

            // Fields list
            val evs = evListOf(draft)
            val safeEvIdx = selectedEvIdx.coerceIn(0, (evs.size - 1).coerceAtLeast(0))
            val fields = remember(activeCategory, safeEvIdx) { fieldsFor(activeCategory, safeEvIdx) }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (activeCategory == ConfigCategory.Ev) {
                    item(key = "ev_switcher") {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            evs.forEachIndexed { idx, ev ->
                                val active = idx == safeEvIdx
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (active) t.accent else t.sunken)
                                        .border(1.dp, if (active) t.accent else t.border, RoundedCornerShape(50))
                                        .clickable { selectedEvIdx = idx }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        ev.name.ifBlank { "Vehicle ${idx + 1}" },
                                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (active) t.onAccent else t.ink,
                                    )
                                }
                            }
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(t.accent.copy(alpha = 0.14f))
                                    .border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(50))
                                    .clickable {
                                        val next = evs + EvConfig()
                                        draft = draft.withEvs(next)
                                        selectedEvIdx = next.lastIndex
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Add, null, tint = t.accent, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add EV", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent)
                            }
                            if (evs.size > 1) {
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(t.alert.copy(alpha = 0.12f))
                                        .clickable {
                                            val next = evs.toMutableList().also { it.removeAt(safeEvIdx) }
                                            draft = draft.withEvs(next)
                                            selectedEvIdx = (safeEvIdx - 1).coerceAtLeast(0)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.DeleteOutline, "Remove EV", tint = t.alert, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Remove", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.alert)
                                }
                            }
                        }
                    }
                }
                items(fields, key = { "${activeCategory.name}:$safeEvIdx:${it.label}" }) { field ->
                    when (field) {
                        is ConfigField.SingleEntity -> {
                            val currentId = field.get(draft)
                            val live = currentId.takeIf { it.isNotBlank() }?.let { entities[it] }
                            WcCard(padding = 14.dp, onClick = { pickingSingle = field }) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(field.label, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                        Spacer(Modifier.height(2.dp))
                                        if (currentId.isNotBlank()) {
                                            Text(
                                                live?.name ?: currentId,
                                                style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                                                color = t.accent,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                currentId,
                                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                                color = t.inkMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        } else {
                                            Text(field.hint, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                                        }
                                    }
                                    if (live != null) {
                                        Spacer(Modifier.width(8.dp))
                                        Box(
                                            Modifier.widthIn(max = 110.dp).clip(RoundedCornerShape(8.dp)).background(t.sunken).padding(horizontal = 8.dp, vertical = 4.dp),
                                        ) {
                                            Text(
                                                liveValueLabel(live),
                                                style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                                color = t.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (currentId.isNotBlank()) {
                                        Spacer(Modifier.width(8.dp))
                                        Box(
                                            Modifier.size(30.dp).clip(CircleShape).background(t.sunken).clickable { draft = field.set(draft, "") },
                                            contentAlignment = Alignment.Center,
                                        ) { Icon(Icons.Filled.Close, "Clear", tint = t.inkMuted, modifier = Modifier.size(16.dp)) }
                                    }
                                }
                            }
                        }

                        is ConfigField.MultiEntity -> {
                            val selectedIds = field.get(draft)
                            WcCard(padding = 14.dp, onClick = { pickingMulti = field }) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(field.label, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            if (selectedIds.isEmpty()) field.hint else "${selectedIds.size} selected — tap to edit",
                                            style = WcType.bodySm.copy(fontSize = 12.sp),
                                            color = if (selectedIds.isEmpty()) t.inkMuted else t.accent,
                                        )
                                    }
                                }
                                if (selectedIds.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        selectedIds.take(8).forEach { id ->
                                            Box(
                                                Modifier.clip(RoundedCornerShape(8.dp)).background(t.sunken).padding(horizontal = 8.dp, vertical = 4.dp),
                                            ) {
                                                Text(entities[id]?.name ?: id, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        if (selectedIds.size > 8) {
                                            Box(
                                                Modifier.clip(RoundedCornerShape(8.dp)).background(t.sunken).padding(horizontal = 8.dp, vertical = 4.dp),
                                            ) {
                                                Text("+${selectedIds.size - 8} more", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        is ConfigField.TextValue -> {
                            WcCard(padding = 14.dp) {
                                Text(field.label, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Spacer(Modifier.height(2.dp))
                                Text(field.hint, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = field.get(draft),
                                    onValueChange = { draft = field.set(draft, it) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    textStyle = WcType.bodySm,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pickingSingle?.let { field ->
        EntityPickerDialog(
            title = field.label,
            entities = entities,
            domains = field.domains,
            deviceClass = field.deviceClass,
            keywords = field.keywords,
            selected = setOfNotNull(field.get(draft).takeIf { it.isNotBlank() }),
            multiSelect = false,
            onConfirm = { chosen ->
                draft = field.set(draft, chosen.firstOrNull().orEmpty())
                pickingSingle = null
            },
            onDismiss = { pickingSingle = null },
        )
    }

    pickingMulti?.let { field ->
        EntityPickerDialog(
            title = field.label,
            entities = entities,
            domains = field.domains,
            deviceClass = null,
            keywords = emptyList(),
            selected = field.get(draft).toSet(),
            multiSelect = true,
            onConfirm = { chosen ->
                draft = field.set(draft, chosen.sorted())
                pickingMulti = null
            },
            onDismiss = { pickingMulti = null },
        )
    }
}

@Composable
private fun EntityPickerDialog(
    title: String,
    entities: Map<String, Entity>,
    domains: Set<String>,
    deviceClass: String?,
    keywords: List<String>,
    selected: Set<String>,
    multiSelect: Boolean,
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    var query by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(domains.isEmpty()) }
    var working by remember(selected) { mutableStateOf(selected) }
    val listState = rememberLazyListState()

    LaunchedEffect(query, showAll) {
        listState.scrollToItem(0)
    }

    val filtered = remember(entities, query, showAll, domains, deviceClass, keywords) {
        val q = query.trim().lowercase()
        entities.values
            .asSequence()
            .filter { e ->
                if (!showAll && domains.isNotEmpty() && e.domain !in domains) return@filter false
                if (q.isNotEmpty()) {
                    q in e.id.lowercase() || q in e.name.lowercase()
                } else true
            }
            .sortedWith(
                compareByDescending<Entity> { it.id in selected }
                    .thenByDescending { e -> if (deviceClass != null && e.str("device_class") == deviceClass) 1 else 0 }
                    .thenByDescending { e ->
                        val txt = "${e.id} ${e.name}".lowercase()
                        if (keywords.any { it in txt }) 1 else 0
                    }
                    .thenByDescending { it.state != "unavailable" && it.state != "unknown" }
                    .thenBy { it.name.lowercase() },
            )
            .take(150)
            .toList()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable(onClick = onDismiss)
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search name or entity_id…", style = WcType.bodySm) },
                    leadingIcon = { Icon(Icons.Filled.Search, null, tint = t.inkMuted, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = WcType.bodySm,
                )
                if (domains.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val domLabel = domains.joinToString(", ")
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (!showAll) t.accent else t.sunken)
                                .clickable { showAll = false }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("Matching ($domLabel)", style = WcType.bodySm.copy(fontSize = 12.sp), color = if (!showAll) t.onAccent else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (showAll) t.accent else t.sunken)
                                .clickable { showAll = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("All entities", style = WcType.bodySm.copy(fontSize = 12.sp), color = if (showAll) t.onAccent else t.ink, maxLines = 1, softWrap = false)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (filtered.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("No matching entities found.", style = WcType.bodySm, color = t.inkMuted)
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(filtered, key = { it.id }) { e ->
                            val isSel = e.id in working
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isSel) t.accent.copy(alpha = 0.14f) else t.sunken)
                                    .border(1.dp, if (isSel) t.accent else Color.Transparent, RoundedCornerShape(14.dp))
                                    .clickable {
                                        if (multiSelect) {
                                            working = if (isSel) working - e.id else working + e.id
                                        } else {
                                            onConfirm(setOf(e.id))
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(e.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(e.id, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    liveValueLabel(e),
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                    color = t.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 110.dp),
                                )
                                if (isSel) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(Icons.Filled.Check, null, tint = t.accent, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        if (multiSelect) working = emptySet() else onConfirm(emptySet())
                    }) { Text("Clear") }
                    Row {
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                        if (multiSelect) {
                            TextButton(onClick = { onConfirm(working) }) { Text("Done (${working.size})") }
                        }
                    }
                }
            }
        }
    }
}

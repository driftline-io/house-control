package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.GuestStayConfig
import com.houseconsole.app.core.HomeProfile
import com.houseconsole.app.core.HouseGuideItem
import com.houseconsole.app.core.HouseholdLivingEngine
import com.houseconsole.app.core.HousingModesEngine
import com.houseconsole.app.core.KidRoutine
import com.houseconsole.app.core.QrEncoder
import com.houseconsole.app.core.SafetyPlugRule
import com.houseconsole.app.core.SubMeterGroup
import com.houseconsole.app.core.TariffCalculator
import com.houseconsole.app.core.VirtualThermostatConfig
import com.houseconsole.app.ha.Entity
import kotlin.math.roundToInt

private val HM_EMERALD = Color(0xFF119B67)
private val HM_CORAL = Color(0xFFD93832)
private val HM_COOL = Color(0xFF5B8DEF)
private val HM_TEAL = Color(0xFF14B8A6)
private val HM_INDIGO = Color(0xFF6366F1)

/* -------------------------------------------------------------------------- */
/* #6 MULTI-HOME SWITCHER & PASSIVE CARE-HOME PEACE OF MIND                   */
/* -------------------------------------------------------------------------- */

@Composable
fun CareHomeGlanceStrip(
    glances: List<HousingModesEngine.CareHomeGlance>,
    onRefresh: () -> Unit,
    onSwitchHome: (String) -> Unit,
) {
    if (glances.isEmpty()) return
    val t = LocalWc.current
    val orbTransition = rememberInfiniteTransition(label = "care_orb")
    val orbPulse = orbTransition.animateFloat(
        initialValue = 0.86f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Reverse),
        label = "care_orb_pulse",
    ).value
    Column(Modifier.rise().fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        glances.forEach { g ->
            val accent = when (g.level) {
                HousingModesEngine.CareHomeLevel.NORMAL -> HM_EMERALD
                HousingModesEngine.CareHomeLevel.QUIET_CHECK -> WcTokens.Amber
                HousingModesEngine.CareHomeLevel.OFFLINE -> t.inkMuted
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.14f else 0.09f))
                    .border(1.dp, accent.copy(alpha = if (t.dark) 0.34f else 0.25f), RoundedCornerShape(16.dp))
                    .clickable { onSwitchHome(g.profileId) }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(40.dp)) {
                        val r = (size.minDimension / 2f) * (if (g.level == HousingModesEngine.CareHomeLevel.OFFLINE) 0.85f else orbPulse)
                        drawCircle(accent.copy(alpha = 0.18f), radius = r * 0.95f)
                        drawCircle(accent.copy(alpha = 0.34f), radius = r * 0.62f)
                    }
                    MdiIcon("shield-home", accent, Modifier.size(17.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("CARE HOME · PEACE OF MIND", style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold), color = accent)
                    Text(g.headline, style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(g.detail, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(t.surface.copy(alpha = 0.8f)).clickable(onClick = onRefresh),
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("refresh", accent, Modifier.size(16.dp)) }
            }
        }
    }
}

@Composable
fun HomeSwitcherDialog(
    activeHomeId: String,
    activeHomeName: String,
    savedHomes: List<HomeProfile>,
    onSwitch: (HomeProfile) -> Unit,
    onAddHome: (HomeProfile, String) -> Unit,
    onDeleteHome: (String) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var showAdd by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("holiday") }
    var localUrl by remember { mutableStateOf("") }
    var remoteUrl by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var careExpectedByHour by remember { mutableStateOf(10) }
    var careKeywords by remember { mutableStateOf("kitchen, kettle, fridge, living, hall, motion") }
    var careTempEntityId by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Homes & Care Profiles", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
                Box(Modifier.size(36.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    MdiIcon("close", t.ink, Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("Switch between Home Assistant servers or link an aging parent's Care Home for passive peace-of-mind updates.", style = WcType.bodySm, color = t.inkMuted)
            Spacer(Modifier.height(12.dp))

            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val allHomes = remember(savedHomes, activeHomeId, activeHomeName) {
                    if (savedHomes.any { it.id == activeHomeId }) savedHomes
                    else listOf(HomeProfile(id = activeHomeId, name = activeHomeName.ifBlank { "Primary Home" }, role = "primary")) + savedHomes
                }
                allHomes.forEach { home ->
                    val isActive = home.id == activeHomeId
                    val roleCol = when (home.role) {
                        "care" -> HM_EMERALD
                        "holiday" -> HM_COOL
                        "rental" -> WcTokens.Amber
                        else -> t.accent
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isActive) roleCol.copy(alpha = if (t.dark) 0.18f else 0.10f) else t.sunken)
                            .border(1.dp, if (isActive) roleCol.copy(alpha = 0.45f) else t.border, RoundedCornerShape(14.dp))
                            .clickable { if (!isActive) { onSwitch(home); onClose() } }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(if (home.role == "care") "shield-home" else "home-modern", roleCol, Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(home.name.ifBlank { "Home" }, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                "${home.role.replaceFirstChar(Char::uppercase)}" + if (isActive) " · Active now" else " · Tap to switch",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = if (isActive) roleCol else t.inkMuted,
                            )
                        }
                        if (!isActive && home.id != "primary") {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).clickable { onDeleteHome(home.id) },
                                contentAlignment = Alignment.Center,
                            ) { MdiIcon("delete-outline", HL_CORAL_LOCAL, Modifier.size(16.dp)) }
                        }
                    }
                }

                if (showAdd) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Home name (e.g. Beach House, Mum's House)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("holiday" to "Holiday", "care" to "Care", "rental" to "Rental", "studio" to "Studio").forEach { (k, lbl) ->
                            val sel = role == k
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                    .background(if (sel) t.accent.copy(alpha = 0.18f) else t.sunken)
                                    .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(10.dp))
                                    .clickable { role = k }.padding(horizontal = 4.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    lbl,
                                    style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (sel) t.accent else t.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    OutlinedTextField(value = remoteUrl, onValueChange = { remoteUrl = it }, label = { Text("Remote HTTPS URL (e.g. https://...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = localUrl, onValueChange = { localUrl = it }, label = { Text("Local LAN URL (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text("Long-Lived Access Token (stored in Keystore)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (role == "care") {
                        ConfigStepperRow(
                            label = "Expected morning activity by",
                            valueText = "%02d:00".format(careExpectedByHour),
                            onMinus = { careExpectedByHour = (careExpectedByHour - 1).coerceAtLeast(6) },
                            onPlus = { careExpectedByHour = (careExpectedByHour + 1).coerceAtMost(14) },
                        )
                        OutlinedTextField(
                            value = careKeywords,
                            onValueChange = { careKeywords = it.take(160) },
                            label = { Text("Activity keywords (comma-separated)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = careTempEntityId,
                            onValueChange = { careTempEntityId = it.trim().take(80) },
                            label = { Text("Room temperature sensor entity ID (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.accent)
                            .clickable {
                                if (name.isNotBlank() && (remoteUrl.isNotBlank() || localUrl.isNotBlank()) && token.isNotBlank()) {
                                    val kws = careKeywords.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                                        .ifEmpty { listOf("kitchen", "kettle", "fridge", "living", "hall", "motion") }
                                    onAddHome(
                                        HomeProfile(
                                            id = "home_${System.currentTimeMillis()}",
                                            name = name.trim(),
                                            role = role,
                                            haLocalUrl = AppConfig.normalizeUrl(localUrl),
                                            haRemoteUrl = AppConfig.normalizeUrl(remoteUrl, defaultHttps = true),
                                            careActivityKeywords = kws,
                                            careExpectedByHour = careExpectedByHour,
                                            careTempEntityId = careTempEntityId.trim(),
                                        ),
                                        token.trim(),
                                    )
                                    showAdd = false; name = ""; localUrl = ""; remoteUrl = ""; token = ""; careTempEntityId = ""
                                }
                            }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Save Home Profile", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White) }
                } else {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(12.dp))
                            .clickable { showAdd = true }.padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("+ Add Holiday / Care Home", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent) }
                }
            }
        }
    }
}

private val HL_CORAL_LOCAL = Color(0xFFD93832)

/* -------------------------------------------------------------------------- */
/* #8 RENTER SAFETY PLUGS, LIVE ¢/HR COSTS & VIRTUAL THERMOSTATS              */
/* -------------------------------------------------------------------------- */

@Composable
fun RenterSafetyAlertBanner(
    alerts: List<HousingModesEngine.SafetyPlugAlert>,
    onShutoff: (HousingModesEngine.SafetyPlugAlert) -> Unit,
) {
    if (alerts.isEmpty()) return
    val t = LocalWc.current
    Column(Modifier.rise().fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        alerts.forEach { a ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(HM_CORAL.copy(alpha = if (t.dark) 0.18f else 0.11f))
                    .border(1.dp, HM_CORAL.copy(alpha = 0.42f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(HM_CORAL.copy(alpha = 0.20f)), contentAlignment = Alignment.Center) {
                    MdiIcon("fire", HM_CORAL, Modifier.size(19.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("SAFETY PLUG GUARD", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold), color = HM_CORAL)
                    Text(a.displayName, style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text(a.reason, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(HM_CORAL).clickable { onShutoff(a) }
                        .padding(horizontal = 13.dp, vertical = 8.dp),
                ) { Text("Turn Off", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RunningPlugCostsCard(
    costs: List<HousingModesEngine.RunningPlugCost>,
    onTurnOff: (String) -> Unit,
) {
    if (costs.isEmpty()) return
    val t = LocalWc.current
    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("lightning-bolt", WcTokens.Amber, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("LIVE PLUG RUNNING COSTS", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold), color = t.inkMuted, modifier = Modifier.weight(1f))
            Text("${costs.size} active", style = WcType.label.copy(fontSize = 10.5.sp), color = WcTokens.Amber)
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            costs.take(6).forEach { c ->
                val kwStr = if (c.watts >= 1000.0) "${"%.1f".format(c.watts / 1000.0)} kW" else "${c.watts.roundToInt()} W"
                Row(
                    Modifier
                        .clip(RoundedCornerShape(13.dp))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(13.dp))
                        .clickable { onTurnOff(c.entityId) }
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(c.name, style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1)
                        Text("$kwStr · ${c.rateLabel}", style = WcType.label.copy(fontSize = 10.5.sp), color = WcTokens.Amber)
                    }
                    Spacer(Modifier.width(8.dp))
                    MdiIcon("power", t.inkMuted, Modifier.size(15.dp))
                }
            }
        }
    }
}

@Composable
fun VirtualThermostatCard(
    state: HousingModesEngine.VirtualThermostatState,
    onToggleEnabled: () -> Unit,
    onSetTarget: (Double) -> Unit,
) {
    val t = LocalWc.current
    val isCool = state.config.mode.equals("cool", true)
    val accent = if (!state.isActive) t.inkMuted else if (isCool) HM_COOL else WcTokens.Amber
    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (state.isActive) accent.copy(alpha = 0.16f) else t.sunken),
                contentAlignment = Alignment.Center,
            ) { MdiIcon(if (isCool) "fan" else "radiator", accent, Modifier.size(20.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(state.config.name, style = WcType.body.copy(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1)
                Text("VIRTUAL · ${state.statusText.uppercase()}", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.9.sp), color = accent)
            }
            Box(
                Modifier.size(38.dp).clip(CircleShape)
                    .background(if (state.isActive) accent else t.sunken)
                    .border(1.dp, if (state.isActive) Color.Transparent else t.border, CircleShape)
                    .clickable(onClick = onToggleEnabled),
                contentAlignment = Alignment.Center,
            ) { MdiIcon("power", if (state.isActive) Color.White else t.ink, Modifier.size(18.dp)) }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(
                state.currentTempC?.let { "${"%.1f".format(it)}°" } ?: "—",
                style = WcType.headlineLg.copy(fontWeight = FontWeight.Light, fontSize = 36.sp),
                color = t.ink,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.padding(bottom = 5.dp)) {
                Text("Target ${"%.1f".format(state.config.targetTempC)}°", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = accent)
                Text(if (state.switchOn) "Plug ON" else "Plug standby", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(13.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(13.dp))
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).clickable { onSetTarget((state.config.targetTempC - 0.5).coerceAtLeast(14.0)) },
                contentAlignment = Alignment.Center,
            ) { MdiIcon("minus", t.ink, Modifier.size(18.dp)) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text("${"%.1f".format(state.config.targetTempC)}°", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            }
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).clickable { onSetTarget((state.config.targetTempC + 0.5).coerceAtMost(30.0)) },
                contentAlignment = Alignment.Center,
            ) { MdiIcon("plus", t.ink, Modifier.size(18.dp)) }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* #9 GUEST & SHORT-STAY WELCOME PACK + OFFLINE WI-FI QR CODE DIALOG          */
/* -------------------------------------------------------------------------- */

@Composable
private fun OfflineQrCanvas(payload: String, modifier: Modifier = Modifier) {
    val matrix = remember(payload) {
        if (payload.isBlank()) null else runCatching { QrEncoder.encode(payload) }.getOrNull()
    }
    if (matrix == null) return
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(148.dp)) {
            val quiet = 2
            val total = matrix.size + quiet * 2
            val cell = size.minDimension / total
            for (y in 0 until matrix.size) {
                for (x in 0 until matrix.size) {
                    if (matrix.get(x, y)) {
                        drawRect(
                            color = Color(0xFF111315),
                            topLeft = Offset((x + quiet) * cell, (y + quiet) * cell),
                            size = Size(cell + 0.5f, cell + 0.5f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun GuestWelcomePackDialog(
    homeName: String,
    guestStay: GuestStayConfig,
    isAdmin: Boolean,
    onSave: (GuestStayConfig) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var editMode by remember { mutableStateOf(false) }
    var draft by remember(guestStay) {
        mutableStateOf(
            if (guestStay.guideItems.isEmpty()) guestStay.copy(guideItems = HousingModesEngine.starterHouseGuide()) else guestStay,
        )
    }
    var checkedOut by remember { mutableStateOf(setOf<String>()) }
    val qrPayload = remember(draft.wifiSsid, draft.wifiPassword) {
        HousingModesEngine.buildWifiQrString(draft.wifiSsid, draft.wifiPassword)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 720.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (draft.guestName.isNotBlank()) "Welcome, ${draft.guestName}" else "Welcome to $homeName",
                        style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold),
                        color = t.ink,
                    )
                    val guard = HousingModesEngine.evaluateGuestStayGuardrails(draft, emptyList())
                    Text(
                        if (guard.isActive) "Guest Stay active" + (guard.remainingText?.let { " · $it" }.orEmpty()) + " · Climate ${draft.climateMinC.roundToInt()}°–${draft.climateMaxC.roundToInt()}°"
                        else "Digital House Manual & Wi-Fi",
                        style = WcType.bodySm,
                        color = if (guard.isActive) HM_EMERALD else t.inkMuted,
                    )
                }
                if (isAdmin) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable { editMode = !editMode }.padding(horizontal = 11.dp, vertical = 6.dp),
                    ) { Text(if (editMode) "View" else "Edit", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.accent) }
                    Spacer(Modifier.width(8.dp))
                }
                Box(Modifier.size(36.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    MdiIcon("close", t.ink, Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(14.dp))

            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (editMode) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Guest Stay Mode Active", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Suppresses Away cutbacks & caps thermostat range", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Switch(
                            checked = draft.enabled,
                            onCheckedChange = { draft = draft.copy(enabled = it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = HM_EMERALD, checkedThumbColor = Color.White),
                        )
                    }
                    OutlinedTextField(value = draft.guestName, onValueChange = { draft = draft.copy(guestName = it) }, label = { Text("Guest name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(24 to "1 Day", 48 to "2 Days", 72 to "3 Days", 168 to "7 Days").forEach { (hrs, lbl) ->
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(10.dp))
                                    .clickable { draft = draft.copy(enabled = true, checkoutAtMs = System.currentTimeMillis() + hrs * 3_600_000L) }
                                    .padding(horizontal = 4.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) { Text(lbl, style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                    OutlinedTextField(value = draft.wifiSsid, onValueChange = { draft = draft.copy(wifiSsid = it) }, label = { Text("Guest Wi-Fi Network Name (SSID)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draft.wifiPassword, onValueChange = { draft = draft.copy(wifiPassword = it) }, label = { Text("Guest Wi-Fi Password") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draft.emergencyContacts, onValueChange = { draft = draft.copy(emergencyContacts = it) }, label = { Text("Host / Emergency contact note") }, modifier = Modifier.fillMaxWidth())
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.accent)
                            .clickable {
                                onSave(draft)
                                editMode = false
                            }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Save Guest Welcome Pack", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = Color.White) }
                } else {
                    if (qrPayload.isNotBlank()) {
                        androidx.compose.foundation.layout.BoxWithConstraints(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(18.dp)).padding(14.dp),
                        ) {
                            if (maxWidth < 360.dp) {
                                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OfflineQrCanvas(qrPayload)
                                    Column(Modifier.fillMaxWidth()) {
                                        Text("GUEST WI-FI", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp), color = t.accent)
                                        Spacer(Modifier.height(4.dp))
                                        Text(draft.wifiSsid, style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = t.ink)
                                        if (draft.wifiPassword.isNotBlank()) {
                                            Text("Pass: ${draft.wifiPassword}", style = WcType.bodySm, color = t.inkMuted)
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text("Scan with any phone camera to join instantly.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                                    }
                                }
                            } else {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    OfflineQrCanvas(qrPayload)
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("GUEST WI-FI", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp), color = t.accent)
                                        Spacer(Modifier.height(4.dp))
                                        Text(draft.wifiSsid, style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = t.ink)
                                        if (draft.wifiPassword.isNotBlank()) {
                                            Text("Pass: ${draft.wifiPassword}", style = WcType.bodySm, color = t.inkMuted)
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Text("Scan with any phone camera to join instantly.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                                    }
                                }
                            }
                        }
                    }

                    Text("HOUSE GUIDE", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                    draft.guideItems.forEach { item ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(14.dp)).padding(12.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            MdiIcon(item.icon.ifBlank { "information" }, t.accent, Modifier.size(19.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.title, style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                                Spacer(Modifier.height(2.dp))
                                Text(item.body, style = WcType.bodySm.copy(fontSize = 12.5.sp), color = t.inkMuted)
                            }
                        }
                    }

                    if (draft.emergencyContacts.isNotBlank()) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(WcTokens.Amber.copy(alpha = if (t.dark) 0.16f else 0.10f))
                                .border(1.dp, WcTokens.Amber.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon("bell-ring", WcTokens.Amber, Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("HOST & EMERGENCY", style = WcType.label.copy(fontSize = 10.sp), color = WcTokens.Amber)
                                Text(draft.emergencyContacts, style = WcType.bodySm, color = t.ink)
                            }
                        }
                    }

                    val checklist = draft.checkoutChecklist.ifEmpty { listOf("Turn off lights & AC", "Lock front & back doors", "Leave keys on bench") }
                    Text("CHECK-OUT CHECKLIST", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                    checklist.forEach { step ->
                        val done = step in checkedOut
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (done) HM_EMERALD.copy(alpha = 0.14f) else t.sunken)
                                .border(1.dp, if (done) HM_EMERALD.copy(alpha = 0.36f) else t.border, RoundedCornerShape(12.dp))
                                .clickable { checkedOut = if (done) checkedOut - step else checkedOut + step }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon(if (done) "check-circle" else "circle", if (done) HM_EMERALD else t.inkMuted, Modifier.size(17.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(step, style = WcType.bodySm, color = t.ink)
                        }
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* #10 SHARE-HOUSE LAUNDRY QUEUE & SUB-METER COST SPLIT                       */
/* -------------------------------------------------------------------------- */

@Composable
fun SharedApplianceQueueCard(
    slots: List<HousingModesEngine.SharedApplianceSlot>,
    selfName: String,
    onClaim: (entityId: String, name: String, asNext: Boolean) -> Unit,
    onNudge: (HousingModesEngine.SharedApplianceSlot) -> Unit,
) {
    if (slots.isEmpty()) return
    val t = LocalWc.current
    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("washing-machine", HM_INDIGO, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("SHARED APPLIANCE QUEUE", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold), color = HM_INDIGO, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            slots.forEach { slot ->
                val accent = when {
                    slot.isFinishedWaiting -> WcTokens.Amber
                    slot.isRunning -> HM_COOL
                    else -> HM_EMERALD
                }
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(13.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${slot.name} · ${slot.stateLabel}",
                                style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val who = buildString {
                                if (slot.claimedBy.isNotBlank()) append("In use: ${slot.claimedBy}")
                                if (slot.nextInQueue.isNotBlank()) {
                                    if (isNotEmpty()) append(" · ")
                                    append("Next: ${slot.nextInQueue}")
                                }
                                if (isEmpty()) append("Available — tap to claim")
                            }
                            Text(who, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        Modifier.fillMaxWidth().padding(start = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (slot.canPoliteNudge) {
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(WcTokens.Amber.copy(alpha = 0.20f))
                                    .border(1.dp, WcTokens.Amber.copy(alpha = 0.45f), RoundedCornerShape(50))
                                    .clickable { onNudge(slot) }.padding(horizontal = 10.dp, vertical = 6.dp),
                            ) { Text("Nudge", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = WcTokens.Amber, maxLines = 1, softWrap = false) }
                        }
                        val claimNext = slot.isRunning && slot.claimedBy.isNotBlank() && !slot.claimedBy.equals(selfName, true)
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable { onClaim(slot.entityId, slot.name, claimNext) }.padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                if (claimNext) "Claim Next" else "Claim",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SubMeterSplitCard(splits: List<HousingModesEngine.SubMeterUsage>) {
    if (splits.isEmpty()) return
    val t = LocalWc.current
    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("home-modern", HM_TEAL, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("ZONE & GRANNY-FLAT ENERGY SPLIT", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold), color = HM_TEAL)
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            splits.forEach { s ->
                val kwStr = if (s.liveWatts >= 1000.0) "${"%.2f".format(s.liveWatts / 1000.0)} kW" else "${s.liveWatts.roundToInt()} W"
                val todayCost = TariffCalculator.formatMoney(s.dailyCost, s.currencySymbol)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(13.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.group.name, style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text("Live $kwStr · ${"%.1f".format(s.dailyKwh)} kWh today", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(todayCost, style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold), color = HM_TEAL)
                        Text("${TariffCalculator.formatCents(s.liveCostPerHour, s.currencySymbol)}/hr", style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* UNIFIED LIVING MODES & HOUSING SETUP HUB DIALOG (FROM SETTINGS)            */
/* -------------------------------------------------------------------------- */

@Composable
fun LivingModesHubDialog(
    appConfig: AppConfig,
    entities: Map<String, Entity>,
    onUpdateAppConfig: ((AppConfig) -> AppConfig) -> Unit,
    onSaveEntityConfig: (EntityConfig) -> Unit,
    onOpenBatons: () -> Unit,
    onOpenHomeSwitcher: () -> Unit,
    onOpenGuestPack: () -> Unit,
    onOpenPreFlight: () -> Unit,
    areas: List<com.houseconsole.app.ha.Area> = emptyList(),
    haAccounts: List<com.houseconsole.app.ha.HaSocket.HaAccount> = emptyList(),
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val ec = appConfig.entities
    val switches = remember(entities) { entities.values.filter { it.domain == "switch" && it.available }.sortedBy { it.name.lowercase() } }
    val tempSensors = remember(entities) {
        entities.values.filter { it.domain == "sensor" && it.available && it.str("device_class") == "temperature" }.sortedBy { it.name.lowercase() }
    }
    var subEditor by remember { mutableStateOf<String?>(null) } // "departure" | "pet" | "kids" | "renter" | "submeters" | "tariff_climate" | "choreo"

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 740.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Household & Living Modes", style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold), color = t.ink)
                    Text("Tailor House Console for families, seniors, renters, pets, guests & multi-home living.", style = WcType.bodySm, color = t.inkMuted)
                }
                Box(Modifier.size(36.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    MdiIcon("close", t.ink, Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(14.dp))

            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // #5 Adaptive Interface Mode
                Text("INTERFACE MODE (THIS DEVICE)", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AppConfig.UI_MODE_STANDARD to "Standard",
                        AppConfig.UI_MODE_SIMPLE to "Simple",
                        AppConfig.UI_MODE_SENIOR to "Senior Large",
                    ).forEach { (m, lbl) ->
                        val sel = appConfig.uiMode == m
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(if (sel) t.accent.copy(alpha = 0.18f) else t.sunken)
                                .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(12.dp))
                                .clickable { onUpdateAppConfig { it.copy(uiMode = m) } }
                                .padding(horizontal = 6.dp, vertical = 11.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                lbl,
                                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = if (sel) t.accent else t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Quick launchers for #2, #3, #6, #9
                @Composable
                fun hubRow(icon: String, tint: Color, title: String, sub: String, actionLabel: String, onClick: () -> Unit) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(14.dp))
                            .clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(icon, tint, Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(title, style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(sub, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(actionLabel, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = tint, maxLines = 1, softWrap = false)
                    }
                }

                hubRow("check-circle", HM_EMERALD, "Pass the Baton Check-Offs", "${ec.batons.batons.size} configured (pets, dishwasher, meds, bins)", "Manage") { onClose(); onOpenBatons() }
                hubRow("rocket-launch", WcTokens.Amber, "Pre-Flight Leaving Check", "Scan open doors, locks, plugs, AC & rain before leaving", "Run") { onClose(); onOpenPreFlight() }
                val unitPrefs = LocalUnitPrefs.current
                val minRangeLabel = com.houseconsole.app.core.HouseUnits.formatDistanceKm(ec.departureArrival.minEvRangeKm.toDouble(), imperial = unitPrefs.isImperialDistance)
                fun fmtHour(h: Int): String = if (unitPrefs.use12HourClock) {
                    val h12 = if (h % 12 == 0) 12 else h % 12
                    val ap = if (h % 24 < 12) "am" else "pm"
                    "$h12$ap"
                } else {
                    "%02d:00".format(h % 24)
                }
                hubRow("navigation-variant", HM_COOL, "Pre-Flight & Arrival Rules", "Min EV $minRangeLabel · Late arrival ${fmtHour(ec.departureArrival.lateArrivalStartHour)}–${fmtHour(ec.departureArrival.lateArrivalEndHour)}", "Configure") { subEditor = "departure" }
                hubRow("home-modern", HM_COOL, "Homes & Care-Home Profiles", "${appConfig.savedHomes.size.coerceAtLeast(1)} saved home profiles", "Switch") { onClose(); onOpenHomeSwitcher() }
                hubRow("qrcode", HM_INDIGO, "Guest & Short-Stay Welcome Pack", if (ec.guestStay.enabled) "Guest Stay active" else "Wi-Fi QR, house guide & climate guardrails", "Open") { onClose(); onOpenGuestPack() }
                hubRow("thermostat", Color(0xFF1684C4), "Tariff & Solar Climate Advisor", "Peak shift ${ec.tariffClimate.peakShiftDeltaC}° · Pre-cool ${ec.tariffClimate.preCoolTargetC}° / heat ${ec.tariffClimate.preHeatTargetC}°", "Rules") { subEditor = "tariff_climate" }
                hubRow("movie-open", Color(0xFF8B5CF6), "Choreography, Focus & Fridge", "Movie dim, TV PiP, focus plugs & shopping todo list", "Configure") { subEditor = "choreo" }

                // #4 Pet Guardian toggle + visual configure button
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(14.dp))
                        .clickable { subEditor = "pet" }
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("shield-home", HM_EMERALD, Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Pet Thermal & Alone Safety", style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text("${ec.petGuardian.petNames.ifBlank { "Pets" }} · ${ec.petGuardian.minSafeTempC.roundToInt()}°–${ec.petGuardian.maxSafeTempC.roundToInt()}° · Tap to configure", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                    }
                    Switch(
                        checked = ec.petGuardian.enabled,
                        onCheckedChange = { onSaveEntityConfig(ec.copy(petGuardian = ec.petGuardian.copy(enabled = it))) },
                        colors = SwitchDefaults.colors(checkedTrackColor = HM_EMERALD, checkedThumbColor = Color.White),
                    )
                }

                // #7 Kids' Morning & Bedtime Launchpad quick seed + full builder
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(14.dp))
                        .clickable { subEditor = "kids" }
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("school", WcTokens.Amber, Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Kids' Morning & Bedtime Launchpad", style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text(if (ec.kidRoutines.isEmpty()) "Tap to build routines or toggle starter pack" else "${ec.kidRoutines.size} routines · Tap to edit steps", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                    }
                    Switch(
                        checked = ec.kidRoutines.any { it.enabled },
                        onCheckedChange = { on ->
                            val next = if (on && ec.kidRoutines.isEmpty()) {
                                listOf(HouseholdLivingEngine.starterKidMorningRoutine(), HouseholdLivingEngine.starterKidBedtimeRoutine())
                            } else ec.kidRoutines.map { it.copy(enabled = on) }
                            onSaveEntityConfig(ec.copy(kidRoutines = next))
                        },
                        colors = SwitchDefaults.colors(checkedTrackColor = WcTokens.Amber, checkedThumbColor = Color.White),
                    )
                }

                // #8 Renter Mode: plug costs + visual editor for plugs & virtual thermostats
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(14.dp))
                        .clickable { subEditor = "renter" }
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("lightning-bolt", WcTokens.Amber, Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Renter Mode · Plug Costs & Safety", style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text("${ec.renter.safetyPlugs.size} safety plugs · ${ec.renter.virtualThermostats.size} virtual thermostats", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                    }
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable { subEditor = "renter" }.padding(horizontal = 10.dp, vertical = 6.dp),
                    ) { Text("Configure", style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = WcTokens.Amber) }
                }

                // #10 Share-House Laundry Queue & Sub-Meter Split
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(14.dp))
                        .clickable { subEditor = "submeters" }
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("washing-machine", HM_INDIGO, Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Share-House Laundry Queue & Split", style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text("${ec.sharedLiving.subMeters.size} sub-meter groups · Tap to manage zones", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                    }
                    Switch(
                        checked = ec.sharedLiving.enabled,
                        onCheckedChange = { onSaveEntityConfig(ec.copy(sharedLiving = ec.sharedLiving.copy(enabled = it))) },
                        colors = SwitchDefaults.colors(checkedTrackColor = HM_INDIGO, checkedThumbColor = Color.White),
                    )
                }
            }
        }
    }

    when (subEditor) {
        "departure" -> DepartureArrivalConfigDialog(
            initial = ec.departureArrival,
            entities = entities,
            onSave = { onSaveEntityConfig(ec.copy(departureArrival = it)) },
            onClose = { subEditor = null },
        )
        "pet" -> PetGuardianConfigDialog(
            initial = ec.petGuardian,
            entities = entities,
            areas = areas,
            onSave = { onSaveEntityConfig(ec.copy(petGuardian = it)) },
            onClose = { subEditor = null },
        )
        "kids" -> KidRoutinesConfigDialog(
            initial = ec.kidRoutines,
            entities = entities,
            haAccounts = haAccounts,
            onSave = { onSaveEntityConfig(ec.copy(kidRoutines = it)) },
            onClose = { subEditor = null },
        )
        "renter" -> RenterConfigDialog(
            initial = ec.renter,
            entities = entities,
            areas = areas,
            onSave = { onSaveEntityConfig(ec.copy(renter = it)) },
            onClose = { subEditor = null },
        )
        "submeters" -> SubMetersConfigDialog(
            initial = ec.sharedLiving,
            entities = entities,
            onSave = { onSaveEntityConfig(ec.copy(sharedLiving = it)) },
            onClose = { subEditor = null },
        )
        "tariff_climate" -> TariffClimateConfigDialog(
            initial = ec.tariffClimate,
            onSave = { onSaveEntityConfig(ec.copy(tariffClimate = it)) },
            onClose = { subEditor = null },
        )
        "choreo" -> ChoreographyAndLivingEditorDialog(
            initialChoreography = ec.choreography,
            initialLifeEvents = ec.lifeEventModes,
            initialFridge = ec.fridgeBoard,
            entities = entities,
            areas = areas,
            onSave = { nextC, nextL, nextF ->
                onSaveEntityConfig(ec.copy(choreography = nextC, lifeEventModes = nextL, fridgeBoard = nextF))
            },
            onClose = { subEditor = null },
        )
    }
}

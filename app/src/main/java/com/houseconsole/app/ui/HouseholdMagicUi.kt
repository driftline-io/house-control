package com.houseconsole.app.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Power
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SolarPower
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.HouseholdMagic
import com.houseconsole.app.core.LenaSafetiesRuntime
import com.houseconsole.core.ha.AckOrigin
import com.houseconsole.app.core.ServiceCallSpec
import kotlin.math.roundToInt
import androidx.core.net.toUri

/* -------------------------------------------------------------------------- */
/* 2.1 EMERGENCY CHOREOGRAPHY FULL-SCREEN OVERLAY                             */
/* -------------------------------------------------------------------------- */

@Composable
fun EmergencyOverlayDialog(
    emergency: HouseholdMagic.EmergencyState,
    has3d: Boolean,
    isUserAway: Boolean = false,
    onRunEmergencyActions: (() -> Unit)?,
    onOpenRoom: ((String) -> Unit)? = null,
    onShowIn3d: ((String?) -> Unit)? = null,
    onSilenceRoomsToo: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val isLeak = emergency.kind == "leak"
    val isGas = emergency.kind == "gas"
    val isLifeSafety = emergency.kind in setOf("fire", "co", "gas", "alarm", "safety")
    EmergencyAlarmToneEffect(emergency.id, isLifeSafety)
    val accentRed = Color(0xFFD93832)
    val leakBlue = Color(0xFF1684C4)
    val heroColor = if (isLeak) leakBlue else accentRed
    val heroIcon = when (emergency.kind) {
        "leak" -> Icons.Filled.WaterDrop
        "alarm" -> Icons.Filled.Security
        else -> Icons.Filled.LocalFireDepartment
    }
    val cardBg = Brush.verticalGradient(
        listOf(
            if (isLeak) Color(0xFF0F1E2E) else Color(0xFF231317),
            Color(0xFF111827),
        ),
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true, dismissOnClickOutside = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xD9090D16))
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(cardBg)
                    .border(1.dp, heroColor.copy(alpha = 0.42f), RoundedCornerShape(28.dp))
                    .padding(horizontal = 24.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(58.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(heroColor.copy(alpha = 0.18f))
                        .border(1.dp, heroColor.copy(alpha = 0.55f), RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(heroIcon, null, tint = heroColor, modifier = Modifier.size(30.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    emergency.title,
                    style = WcType.headlineMd.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                val locationBadge = emergency.areaName?.uppercase() ?: "ROOM NOT ASSIGNED"
                val badgeColor = if (emergency.areaName != null) heroColor else Color(0xFF8A8F98)
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(badgeColor.copy(alpha = 0.18f))
                        .border(1.dp, badgeColor.copy(alpha = 0.36f), RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(
                        locationBadge,
                        style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.1.sp),
                        color = if (emergency.areaName != null) Color.White else Color(0xFFC5C8CE),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(if (isLifeSafety && emergency.kind != "alarm") "${emergency.detail}\nNot a replacement for certified smoke or CO alarms." else emergency.detail, style = WcType.bodySm.copy(fontSize = 14.sp, lineHeight = 20.sp), color = Color(0xFFC5C8CE), textAlign = TextAlign.Center)
                if (isGas) {
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.clip(RoundedCornerShape(50)).background(accentRed.copy(alpha = 0.22f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
                        Text("SPARK-SAFE · WALL SWITCHES UNTOUCHED", style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), color = Color.White)
                    }
                } else if (isLifeSafety) {
                    Spacer(Modifier.height(8.dp))
                    Text("Escalates every 30s → 2m → 5m → 15m · 2s pauses for \"Stop\"", style = WcType.bodySm.copy(fontSize = 11.sp), color = Color(0xFF9CA3AF), textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(22.dp))

                if (onRunEmergencyActions != null && emergency.emergencyCalls.isNotEmpty() && emergency.actionLabel.isNotBlank()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(15.dp))
                            .background(heroColor)
                            .clickable(onClick = onRunEmergencyActions)
                            .padding(vertical = 14.dp, horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            emergency.actionLabel,
                            style = WcType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }

                val showCall000 = !isLeak
                val showOpenRoom = emergency.areaId != null && onOpenRoom != null
                val show3d = has3d && onShowIn3d != null
                if (showCall000 || showOpenRoom || show3d) {
                    val actionCount = listOf(showCall000, showOpenRoom, show3d).count { it }
                    val useStacked = actionCount >= 3
                    @Composable
                    fun EmergencySecondaryBtn(
                        icon: androidx.compose.ui.graphics.vector.ImageVector,
                        label: String,
                        btnMod: Modifier,
                        onClick: () -> Unit,
                    ) {
                        Row(
                            btnMod
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.09f))
                                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
                                .clickable(onClick = onClick)
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(icon, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(
                                label,
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    val emergencyDial = com.houseconsole.app.core.SafetyAndTruthHelpers.emergencyDialNumber()
                    if (useStacked) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (showCall000) {
                                    EmergencySecondaryBtn(Icons.Filled.Call, "Call $emergencyDial", Modifier.weight(1f)) {
                                        runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, "tel:$emergencyDial".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    }
                                }
                                if (show3d) {
                                    EmergencySecondaryBtn(Icons.Filled.Home, "Show in 3D", Modifier.weight(1f)) {
                                        onShowIn3d?.invoke(emergency.areaId)
                                    }
                                }
                            }
                            val emAreaId = emergency.areaId
                            if (showOpenRoom && emAreaId != null) {
                                EmergencySecondaryBtn(Icons.Filled.Home, "Open ${emergency.areaName ?: "Room"}", Modifier.fillMaxWidth()) {
                                    onOpenRoom?.invoke(emAreaId)
                                }
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (showCall000) {
                                EmergencySecondaryBtn(Icons.Filled.Call, "Call $emergencyDial", Modifier.weight(1f)) {
                                    runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, "tel:$emergencyDial".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                }
                            }
                            val emAreaId = emergency.areaId
                            if (showOpenRoom && emAreaId != null) {
                                EmergencySecondaryBtn(Icons.Filled.Home, "Open ${emergency.areaName ?: "Room"}", Modifier.weight(1f)) {
                                    onOpenRoom?.invoke(emAreaId)
                                }
                            }
                            if (show3d) {
                                EmergencySecondaryBtn(Icons.Filled.Home, "Show in 3D", Modifier.weight(1f)) {
                                    onShowIn3d?.invoke(emergency.areaId)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                val ackOrigin = if (isUserAway) AckOrigin.PHONE_AWAY else AckOrigin.PHONE_AT_HOME
                val ackPlan = LenaSafetiesRuntime.acknowledgePreview(ackOrigin)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .clickable {
                            LenaSafetiesRuntime.acknowledgeEmergency(ackOrigin)
                            onDismiss()
                        }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (isUserAway) "Silence My Phone Only (Keep Rooms Loud)" else "Acknowledge & Quiet Rooms",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = Color(0xFFD1D5DB),
                    )
                }
                if (ackPlan.offerQuietRoomsButton) {
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.04f))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                            .clickable {
                                LenaSafetiesRuntime.acknowledgeEmergency(AckOrigin.PHONE_AWAY, forceQuietRooms = true)
                                onSilenceRoomsToo?.invoke()
                                onDismiss()
                            }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Quiet Home Rooms Too",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                            color = Color(0xFF9CA3AF),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun EmergencyOverlayHost(
    entities: Map<String, com.houseconsole.app.ha.Entity>,
    areas: List<com.houseconsole.app.ha.Area>,
    areaOf: Map<String, String>,
    appConfig: com.houseconsole.app.core.AppConfig,
    ownerPersonId: String?,
    canRunEmergencyControls: Boolean,
    canUse3d: Boolean,
    acknowledgedEmergencyId: String?,
    onAcknowledge: (String) -> Unit,
    onRunCalls: (List<ServiceCallSpec>) -> Unit,
    onOpenRoom: (String) -> Unit,
    onShowIn3d: (String?, String) -> Unit,
) {
    val activeEmergency = androidx.compose.runtime.remember(entities, areas, areaOf, appConfig) {
        HouseholdMagic.detectEmergency(entities, appConfig, areas, areaOf)
    } ?: return
    if (activeEmergency.id == acknowledgedEmergencyId) return
    val isAway = androidx.compose.runtime.remember(entities, ownerPersonId) {
        LenaSafetiesRuntime.isCurrentUserAway(entities, ownerPersonId)
    }
    EmergencyOverlayDialog(
        emergency = activeEmergency,
        has3d = canUse3d,
        isUserAway = isAway,
        onRunEmergencyActions = if (canRunEmergencyControls) ({
            onRunCalls(activeEmergency.emergencyCalls)
            onAcknowledge(activeEmergency.id)
        }) else null,
        onOpenRoom = if (canRunEmergencyControls) ({ areaId ->
            onAcknowledge(activeEmergency.id)
            onOpenRoom(areaId)
        }) else null,
        onShowIn3d = if (canUse3d) ({ areaId ->
            onAcknowledge(activeEmergency.id)
            val banner = "${activeEmergency.title}${activeEmergency.areaName?.let { " · $it" }.orEmpty()}"
            onShowIn3d(areaId, banner)
        }) else null,
        onDismiss = { onAcknowledge(activeEmergency.id) },
    )
}

/* -------------------------------------------------------------------------- */
/* 1.2 ARRIVAL CHOREOGRAPHY CARD                                              */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArrivalChoreographyCard(
    plan: HouseholdMagic.ArrivalPlan,
    onRunAction: (String, List<ServiceCallSpec>) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val emerald = Color(0xFF119B67)
    SwipeToDismissCard(itemKey = plan.id, cornerRadiusDp = 22, onDismiss = onDismiss) {
        WcCard(padding = 18.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(emerald.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.DirectionsCar, null, tint = emerald, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    val etaText = if (plan.etaMinutes >= 60) {
                        "${plan.etaMinutes / 60}H ${plan.etaMinutes % 60}M"
                    } else {
                        "${plan.etaMinutes.coerceAtLeast(1)}M"
                    }
                    Text(
                        "ARRIVING SOON · ~$etaText",
                        style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp),
                        color = emerald,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${plan.personName} is almost home",
                        style = WcType.body.copy(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Dismiss", tint = t.inkMuted, modifier = Modifier.size(15.dp)) }
            }
            Spacer(Modifier.height(8.dp))
            Text(plan.summary, style = WcType.bodySm, color = t.inkMuted)
            if (plan.prepareCalls.isNotEmpty() || plan.unlockCall != null) {
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (plan.prepareCalls.isNotEmpty()) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(emerald)
                                .clickable { onRunAction("Prepare for ${plan.personName}", plan.prepareCalls) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text("Prepare Home", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                        }
                    }
                    if (plan.unlockCall != null) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable { onRunAction("Unlock ${plan.lockName ?: "door"}", listOf(plan.unlockCall)) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text("Unlock ${plan.lockName ?: "Door"}", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 4.3 DAILY BRIEF & EVENING WRAP CARD                                        */
/* -------------------------------------------------------------------------- */

@Composable
fun DailyBriefCard(
    brief: HouseholdMagic.DailyBrief,
    onRunAction: (String, List<ServiceCallSpec>) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val tint = if (brief.isEvening) Color(0xFF6366F1) else WcTokens.Amber
    val icon = if (brief.isEvening) Icons.Filled.Bedtime else Icons.Filled.WbSunny

    SwipeToDismissCard(itemKey = brief.id, cornerRadiusDp = 22, onDismiss = onDismiss) {
        WcCard(padding = 18.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (brief.isEvening) "EVENING WRAP" else "MORNING BRIEF",
                        style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp),
                        color = tint,
                    )
                    Text(
                        brief.headline,
                        style = WcType.body.copy(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Dismiss", tint = t.inkMuted, modifier = Modifier.size(15.dp)) }
            }
            if (!brief.binOrDeliveryNote.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(tint.copy(alpha = if (t.dark) 0.16f else 0.11f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        brief.binOrDeliveryNote,
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp),
                        color = t.ink,
                    )
                }
            }
            if (brief.bullets.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    brief.bullets.forEach { line ->
                        Text("• $line", style = WcType.bodySm.copy(fontSize = 12.5.sp), color = t.inkMuted)
                    }
                }
            }
            if (brief.actionLabel != null && brief.actionCalls.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(tint)
                        .clickable { onRunAction(brief.actionLabel, brief.actionCalls) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(brief.actionLabel, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

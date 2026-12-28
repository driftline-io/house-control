package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.HouseholdLivingEngine

@Composable
fun PetGuardianCard(
    status: HouseholdLivingEngine.PetGuardianStatus,
    onRecover: () -> Unit,
    onToggleManualArm: () -> Unit,
    onPeekCamera: ((String) -> Unit)? = null,
) {
    val t = LocalWc.current
    val isAlert = status.alertState == HouseholdLivingEngine.PetAlertState.TOO_HOT ||
        status.alertState == HouseholdLivingEngine.PetAlertState.TOO_COLD
    val accent = when (status.alertState) {
        HouseholdLivingEngine.PetAlertState.TOO_HOT -> HL_CORAL
        HouseholdLivingEngine.PetAlertState.TOO_COLD -> HL_COOL
        HouseholdLivingEngine.PetAlertState.NEEDS_SUNSET_LIGHT -> WcTokens.Amber
        HouseholdLivingEngine.PetAlertState.SAFE -> if (status.armed) HL_EMERALD else t.inkMuted
    }

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.18f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(if (isAlert) "shield-alert" else "shield-home", accent, Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (status.armed) "PET GUARDIAN · ARMED" else "PET GUARDIAN",
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                    color = accent,
                )
                Text(status.headline, style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(status.detail, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 2)
            }
            Spacer(Modifier.width(8.dp))
            var guardianBusy by remember(status.alertState, status.armed) { mutableStateOf(false) }
            LaunchedEffect(guardianBusy) { if (guardianBusy) { kotlinx.coroutines.delay(900); guardianBusy = false } }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (status.recoveryLabel != null && status.recoveryCalls.isNotEmpty()) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(accent)
                            .clickable(enabled = !guardianBusy) {
                                guardianBusy = true
                                onRecover()
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(if (guardianBusy) "…" else status.recoveryLabel, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = if (isAlert) Color.White else Color(0xFF111318), maxLines = 1, softWrap = false)
                    }
                } else {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable(enabled = !guardianBusy) {
                                guardianBusy = true
                                onToggleManualArm()
                            }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    ) {
                        Text(
                            when {
                                guardianBusy -> "…"
                                status.armed -> "Disarm"
                                else -> "Arm Now"
                            },
                            style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (status.cameraEntityId != null && onPeekCamera != null) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable { onPeekCamera(status.cameraEntityId) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MdiIcon("cctv", t.inkMuted, Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Peek", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.core.ha.CoreTactileAndSpatialPhysics

/**
 * Approach & Bloom ("House Breathe") Tier-2 floating capsule bar:
 * Surfaces 3 calm, contextual personal controls when someone walks close to the wall panel.
 * Completely static entrance/exit in MotionLevel.STILL.
 */
@Composable
fun ApproachBloomBar(
    visible: Boolean,
    personName: String?,
    areaName: String?,
    lightsOnInRoom: Int,
    tempC: Double?,
    playingMediaTitle: String?,
    frontDoorLocked: Boolean?,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val actions = CoreTactileAndSpatialPhysics.ApproachBloomEngine.selectPersonalControls(
        personName = personName,
        areaName = areaName,
        lightsOnInRoom = lightsOnInRoom,
        tempC = tempC,
        playingMediaTitle = playingMediaTitle,
        frontDoorLocked = frontDoorLocked,
    )
    AnimatedVisibility(
        visible = visible && actions.isNotEmpty(),
        modifier = modifier,
        enter = if (isStill) EnterTransition.None else fadeIn(tween(260, easing = Motion.EaseOut)) + slideInVertically(tween(300, easing = Motion.EaseOut)) { it / 2 },
        exit = if (isStill) ExitTransition.None else fadeOut(tween(200, easing = Motion.EaseOut)) + slideOutVertically(tween(200, easing = Motion.EaseOut)) { it / 2 },
    ) {
        val eyebrow = listOfNotNull(
            "NEAR",
            personName?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
                ?: areaName?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(),
        ).joinToString(" · ")
        Column(
            Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xD90E1420))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                eyebrow,
                style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold),
                color = Color(0xFF9FB0C8),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                actions.forEach { act ->
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                            .clickable { onAction(act.id) }
                            .padding(horizontal = 13.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(act.icon, Color(0xFFF3F6FB), Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            act.label,
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = Color(0xFFF3F6FB),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

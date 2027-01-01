package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.MainConsoleCoordinator
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.TabAttentionEngine
import com.houseconsole.app.core.TabAttentionItem
import com.houseconsole.app.core.TabAttentionSeverity
import com.houseconsole.app.core.TabAttentionSummary
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.CoreAttentionDismissalSync
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy
import com.houseconsole.core.ha.HouseControlProtocol
import kotlinx.coroutines.launch

@Composable
internal fun rememberTabAttention(
    coordinator: MainConsoleCoordinator,
    config: AppConfig,
    entities: Map<String, Entity>,
    areas: List<Area>,
    areaOf: Map<String, String>,
    weatherFacts: WeatherFacts?,
    familyMessages: List<FamilyMessage>,
    familySenderId: String,
    familyReadByThread: Map<String, Long>,
    deviceId: String,
    isTabletMode: Boolean,
    haBrainState: HouseControlProtocol.StateSnapshot?,
    wanMonitorEnabled: Boolean,
    wanState: CoreVoiceAndProviderPolicy.WanState,
    guestActive: Boolean,
): TabAttentionSummary {
    val unitPrefs = LocalUnitPrefs.current
    val dismissedIds = coordinator.dismissedAttentionIds.value
    val minute = clockMinute() / 60_000L
    val summary = remember(
        config, entities, areas, areaOf, unitPrefs, weatherFacts, familyMessages,
        familySenderId, familyReadByThread, deviceId, isTabletMode, haBrainState,
        wanMonitorEnabled, wanState, dismissedIds, guestActive, minute,
    ) {
        TabAttentionEngine.evaluate(
            config = config,
            entities = entities,
            areas = areas,
            areaOf = areaOf,
            unitPrefs = unitPrefs,
            weatherFacts = weatherFacts,
            familyMessages = familyMessages,
            familySenderId = familySenderId,
            familyReadByThread = familyReadByThread,
            deviceId = deviceId,
            isTabletMode = isTabletMode,
            haBrainState = haBrainState,
            wanMonitorEnabled = wanMonitorEnabled,
            wanState = wanState,
            dismissedIds = dismissedIds,
            guestActive = guestActive,
        )
    }
    LaunchedEffect(summary.activeIds) {
        coordinator.pruneDismissedAttention(summary.activeIds)
    }
    return summary
}

internal fun dispatchTabAttentionOpen(
    item: TabAttentionItem,
    coordinator: MainConsoleCoordinator,
    applySubViewForKey: (String) -> Unit,
    navigateTo: (Tab, String?) -> Unit,
) {
    item.targetSubView?.let(applySubViewForKey)
    when {
        item.targetAreaId != null -> navigateTo(Tab.Areas, item.targetAreaId)
        item.targetChatPeerId != null -> {
            coordinator.openFamilyChat(item.targetChatPeerId, item.targetMessageId)
            navigateTo(Tab.Family, null)
        }
        else -> navigateTo(item.tab, null)
    }
}

internal fun dispatchTabAttentionDismiss(
    id: String,
    visibleItems: List<TabAttentionItem>,
    coordinator: MainConsoleCoordinator,
    ha: com.houseconsole.app.ha.HaSocket,
    useHaBrain: Boolean,
    actorName: String,
    guestActive: Boolean,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    val item = visibleItems.firstOrNull { it.id == id }
    coordinator.dismissAttention(id)
    if (useHaBrain && !guestActive && CoreAttentionDismissalSync.isHouseholdSyncable(id)) {
        val payload = CoreAttentionDismissalSync.dismissAttentionPayload(
            attentionId = id,
            actor = actorName,
            entityChangedMs = item?.occurredAtMs ?: 0L,
        )
        scope.launch {
            ha.callHaBrain(CoreAttentionDismissalSync.CMD_DISMISS_ATTENTION, payload)
        }
    }
}

/**
 * Calm, actionable banner shown at the top of a tab whenever that tab carries a navigation dot,
 * explaining exactly why the dot is present with 1-tap View / Got it controls.
 */
@Composable
fun TabAttentionBanner(
    items: List<TabAttentionItem>,
    onOpenTarget: (TabAttentionItem) -> Unit,
    onDismiss: (String) -> Unit,
    modifier: Modifier = Modifier,
    currentSubView: String? = null,
) {
    val t = LocalWc.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    AnimatedVisibility(
        visible = items.isNotEmpty(),
        enter = if (isStill) EnterTransition.None else fadeIn(tween(Motion.FAST_MS, easing = Motion.EaseOut)),
        exit = if (isStill) ExitTransition.None else fadeOut(tween(Motion.LEAVE_MS, easing = Motion.EaseIn)),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items.forEach { item ->
                val isCritical = item.severity == TabAttentionSeverity.CRITICAL
                val accent = if (isCritical) t.alert else WcTokens.Amber
                val canOpen = item.targetAreaId != null ||
                    item.targetChatPeerId != null ||
                    (item.targetSubView != null && item.targetSubView != currentSubView)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(accent.copy(alpha = if (t.dark) 0.16f else 0.10f))
                        .border(1.dp, accent.copy(alpha = 0.42f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .then(if (canOpen) Modifier.clickable { onOpenTarget(item) } else Modifier),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                item.title,
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item.detail.isNotBlank()) {
                                Text(
                                    item.detail,
                                    style = WcType.bodySm.copy(fontSize = 12.sp),
                                    color = t.inkMuted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (canOpen) {
                        Text(
                            "View",
                            style = WcType.label.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            color = if (isCritical) t.onAlert else Color(0xFF111315),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(accent)
                                .clickable { onOpenTarget(item) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    if (!item.stickyUntilResolved) {
                        Text(
                            "Got it",
                            style = WcType.label.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.surface.copy(alpha = 0.85f))
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable { onDismiss(item.id) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

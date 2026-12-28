package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Celebration
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.NightlightRound
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Weekend
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.CapturedEntityState
import com.houseconsole.app.core.SavedScene
import com.houseconsole.app.core.SceneSnapshotter
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay

/** Reversible bulk/mood/3D action backed by exact pre-action captured states. */
data class UndoAction(
    val id: Long = System.nanoTime(),
    val message: String,
    val states: List<CapturedEntityState>,
    val durationMs: Long = 6_000L,
)

internal val MOOD_ICONS: List<Pair<String, ImageVector>> = listOf(
    "auto_awesome" to Icons.Filled.AutoAwesome,
    "movie" to Icons.Filled.Movie,
    "nightlight" to Icons.Filled.NightlightRound,
    "wb_sunny" to Icons.Filled.WbSunny,
    "restaurant" to Icons.Filled.Restaurant,
    "weekend" to Icons.Filled.Weekend,
    "celebration" to Icons.Filled.Celebration,
    "work" to Icons.Filled.LaptopMac,
)

fun moodIconVector(key: String): ImageVector =
    MOOD_ICONS.firstOrNull { it.first == key }?.second ?: Icons.Filled.AutoAwesome

/**
 * Floating 6-second Undo banner with shrinking progress strip.
 * Used both in the main console and in the full-screen 3D HUD.
 */
@Composable
fun UndoFloatingBar(
    action: UndoAction?,
    onUndo: (UndoAction) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    darkGlass: Boolean = false,
) {
    val t = LocalWc.current
    var shown by remember { mutableStateOf<UndoAction?>(null) }
    if (action != null) shown = action
    val progress = remember(action?.id) { Animatable(1f) }

    LaunchedEffect(action?.id) {
        val current = action ?: return@LaunchedEffect
        progress.snapTo(1f)
        progress.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = current.durationMs.toInt().coerceAtLeast(1000), easing = LinearEasing),
        )
        onDismiss()
    }

    val bg = when {
        darkGlass -> Color(0xE80B0E16)
        t.dark -> Color(0xF0171D2A)
        else -> Color(0xF2141925)
    }
    val borderCol = if (darkGlass) Color(0xFFF5B762).copy(alpha = 0.45f) else Color.White.copy(alpha = 0.14f)
    val accentCol = if (darkGlass) Color(0xFFF5B762) else t.accent

    AnimatedVisibility(
        visible = action != null,
        modifier = modifier,
        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 },
        exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 },
    ) {
        val item = action ?: shown ?: return@AnimatedVisibility
        Column(
            Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(bg)
                .border(1.dp, borderCol, RoundedCornerShape(18.dp)),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Undo, null, tint = accentCol, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    item.message,
                    style = WcType.bodySm.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(accentCol)
                        .clickable { onUndo(item) }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        "Undo",
                        style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
                        color = if (darkGlass) Color(0xFF0B0E16) else Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Box(
                    Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, "Dismiss", tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(15.dp))
                }
            }
            Box(Modifier.fillMaxWidth().height(2.5.dp).background(Color.White.copy(alpha = 0.08f))) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(accentCol),
                )
            }
        }
    }
}

/** Compact Saved Moods strip shown at the top of a room's AreaDetail page. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun RoomMoodsSection(
    areaId: String,
    areaName: String,
    roomMoods: List<SavedScene>,
    onApply: (SavedScene) -> Unit,
    onCaptureNew: () -> Unit,
    onManage: (SavedScene) -> Unit,
) {
    val t = LocalWc.current
    var justAppliedId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(justAppliedId) {
        if (justAppliedId != null) {
            delay(1800)
            justAppliedId = null
        }
    }

    Column(Modifier.rise().fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (roomMoods.isEmpty()) "ROOM MOODS" else "MOODS · LONG-PRESS TO EDIT",
                style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.1.sp),
                color = t.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.accent.copy(alpha = 0.14f))
                    .border(1.dp, t.accent.copy(alpha = 0.32f), RoundedCornerShape(50))
                    .clickable(onClick = onCaptureNew)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Add, null, tint = t.accent, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Save Mood", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
            }
        }
        if (roomMoods.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                roomMoods.forEach { mood ->
                    val ran = justAppliedId == mood.id
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (ran) Color(0xFF119B67).copy(alpha = 0.18f) else t.surface)
                            .border(
                                1.dp,
                                if (ran) Color(0xFF119B67).copy(alpha = 0.5f) else t.border,
                                RoundedCornerShape(50),
                            )
                            .combinedClickable(
                                onClick = {
                                    justAppliedId = mood.id
                                    onApply(mood)
                                },
                                onLongClick = { onManage(mood) },
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (ran) Icons.Filled.Check else moodIconVector(mood.icon),
                            null,
                            tint = if (ran) Color(0xFF119B67) else t.accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            mood.name,
                            style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                            color = t.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "${mood.states.size}",
                            style = WcType.label.copy(fontSize = 10.sp),
                            color = t.inkDim,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/** Dialog to capture current room or whole-home light/blind/switch state into a persistent Saved Mood. */

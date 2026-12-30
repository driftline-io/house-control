package com.houseconsole.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Blinds
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.Text
import com.houseconsole.wear.WearHouseApp
import com.houseconsole.wear.core.FavoriteKind
import com.houseconsole.wear.core.ResolvedWearFavorite
import com.houseconsole.wear.core.WearFavoritePin
import com.houseconsole.wear.core.WearFavoritesResolver
import com.houseconsole.wear.core.WearFavoritesStore
import com.houseconsole.wear.core.WearLiveState
import kotlinx.coroutines.launch

/** Round-screen `2×2` quick Favorites grid for Wear OS with hold-to-confirm on locks & covers. */
@Composable
fun WearFavoritesGrid2x2(
    app: WearHouseApp,
    favorites: List<ResolvedWearFavorite>,
    onEdit: () -> Unit,
    onToast: (String) -> Unit,
) {
    if (favorites.isEmpty()) return
    val scope = rememberCoroutineScope()

    fun triggerFavorite(fav: ResolvedWearFavorite) {
        scope.launch {
            val res = when (fav.kind) {
                FavoriteKind.LIGHT -> app.ha.callService("light", "toggle", listOf(fav.entityId))
                FavoriteKind.SWITCH -> app.ha.callService("switch", "toggle", listOf(fav.entityId))
                FavoriteKind.SCENE -> app.ha.callService("scene", "turn_on", listOf(fav.entityId))
                FavoriteKind.CLIMATE -> app.ha.callService("climate", "toggle", listOf(fav.entityId))
                FavoriteKind.LOCK -> app.ha.callService("lock", if (fav.isActive) "unlock" else "lock", listOf(fav.entityId))
                FavoriteKind.COVER -> app.ha.callService("cover", if (fav.isActive) "close_cover" else "open_cover", listOf(fav.entityId))
            }
            res.onSuccess { onToast(fav.label) }.onFailure { onToast(it.message ?: "Failed") }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        favorites.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pair.forEach { fav ->
                    WearFavoriteTile(
                        fav = fav,
                        onAction = { triggerFavorite(fav) },
                        onHoldHint = { onToast("Hold to confirm") },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        CompactChip(
            onClick = onEdit,
            label = { Text("Edit Favorites", fontSize = 10.sp, maxLines = 1) },
            icon = { Icon(Icons.Filled.Edit, null, modifier = Modifier.size(13.dp)) },
        )
    }
}

@Composable
private fun WearFavoriteTile(
    fav: ResolvedWearFavorite,
    onAction: () -> Unit,
    onHoldHint: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = when (fav.kind) {
        FavoriteKind.LIGHT -> WearColors.Gold
        FavoriteKind.LOCK -> if (fav.isActive) WearColors.Emerald else WearColors.Coral
        FavoriteKind.CLIMATE -> WearColors.Sky
        FavoriteKind.SCENE -> WearColors.Violet
        FavoriteKind.COVER -> WearColors.Sky
        FavoriteKind.SWITCH -> WearColors.Emerald
    }
    val icon = when (fav.kind) {
        FavoriteKind.LIGHT -> Icons.Filled.Lightbulb
        FavoriteKind.LOCK -> if (fav.isActive) Icons.Filled.Lock else Icons.Filled.LockOpen
        FavoriteKind.CLIMATE -> Icons.Filled.Thermostat
        FavoriteKind.SCENE -> Icons.Filled.AutoAwesome
        FavoriteKind.COVER -> Icons.Filled.Blinds
        FavoriteKind.SWITCH -> Icons.Filled.PowerSettingsNew
    }
    val bg = if (fav.isActive) accent.copy(alpha = 0.22f) else WearColors.Surface
    val borderColor = if (fav.isActive) accent.copy(alpha = 0.65f) else Color(0xFF2B3440)
    val tapMod = if (fav.requiresHold) {
        Modifier.pointerInput(fav.entityId) {
            detectTapGestures(onTap = { onHoldHint() }, onLongPress = { onAction() })
        }
    } else {
        Modifier.clickable(onClick = onAction)
    }

    Column(
        modifier
            .height(58.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(18.dp))
            .then(tapMod)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = if (fav.isActive) accent else WearColors.InkMuted, modifier = Modifier.size(16.dp))
        Spacer(Modifier.height(2.dp))
        Text(fav.label, color = WearColors.Ink, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text(fav.stateLabel, color = if (fav.isActive) accent else WearColors.InkMuted, fontSize = 8.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Round-screen picker allowing the user to customize the 4 slots in the `2×2` Favorites Hub & Tile. */
@Composable
fun WearFavoritesEditorScreen(
    live: WearLiveState,
    onDone: () -> Unit,
    onToast: (String) -> Unit,
) {
    val ctx = LocalContext.current
    var pins by remember { mutableStateOf(WearFavoritesStore.loadPins(ctx)) }
    val candidates = remember(live.visibleEntities, live.isRestricted, live.isLockedDown) {
        WearFavoritesResolver.candidateEntities(live)
    }
    var activeSlot by remember { mutableStateOf<Int?>(null) }

    WearListScaffold {
        item {
            Text(
                if (activeSlot == null) "2×2 Favorites" else "Pick Slot ${(activeSlot ?: 0) + 1}",
                color = WearColors.Ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        if (activeSlot == null) {
            for (slot in 0 until WearFavoritesStore.MAX_SLOTS) {
                val curPin = pins.getOrNull(slot)
                val entName = curPin?.entityId?.let { live.visibleEntities[it]?.name ?: curPin.label.ifBlank { it } } ?: "Auto-pick"
                item(key = "slot_$slot") {
                    WearNavChip(
                        label = "Slot ${slot + 1}: $entName",
                        secondary = "Tap to choose",
                        icon = Icons.Filled.Edit,
                        tint = WearColors.Sky,
                        onClick = { activeSlot = slot },
                    )
                }
            }
            item {
                CompactChip(
                    onClick = {
                        WearFavoritesStore.reset(ctx)
                        pins = emptyList()
                        onToast("Reset to auto")
                    },
                    label = { Text("Reset to Auto", fontSize = 10.sp) },
                )
            }
            item {
                CompactChip(onClick = onDone, label = { Text("Done", fontSize = 10.sp) })
            }
        } else {
            candidates.take(24).forEach { ent ->
                item(key = "cand_${ent.id}") {
                    WearNavChip(
                        label = ent.name,
                        secondary = ent.domain.replaceFirstChar { it.uppercase() },
                        icon = when (ent.domain) {
                            "light" -> Icons.Filled.Lightbulb
                            "lock" -> Icons.Filled.Lock
                            "climate" -> Icons.Filled.Thermostat
                            "scene" -> Icons.Filled.AutoAwesome
                            "cover" -> Icons.Filled.Blinds
                            else -> Icons.Filled.PowerSettingsNew
                        },
                        tint = WearColors.Emerald,
                        onClick = {
                            val s = activeSlot ?: return@WearNavChip
                            WearFavoritesStore.setSlot(ctx, s, WearFavoritePin(ent.id, ent.name))
                            pins = WearFavoritesStore.loadPins(ctx)
                            activeSlot = null
                            onToast("Pinned ${ent.name}")
                        },
                    )
                }
            }
            item {
                CompactChip(onClick = { activeSlot = null }, label = { Text("Cancel", fontSize = 10.sp) })
            }
        }
    }
}

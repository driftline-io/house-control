package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.CompoundConciergeEngine
import com.houseconsole.app.core.MoodPainterEngine
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* ========================================================================== */
/* #8A PHOTO-TO-ROOM MOOD PAINTER DIALOG                                      */
/* ========================================================================== */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MoodPainterDialog(
    roomName: String,
    lights: List<Entity>,
    covers: List<Entity> = emptyList(),
    onApply: (palette: MoodPainterEngine.MoodPalette, calls: List<ServiceCallSpec>) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(MoodPainterEngine.PRESETS.first()) }
    var photoPalette by remember { mutableStateOf<MoodPainterEngine.MoodPalette?>(null) }
    var includeCovers by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val extracted = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)?.use { stream ->
                        val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                        val bmp = BitmapFactory.decodeStream(stream, null, opts) ?: return@use null
                        val pixels = IntArray(bmp.width * bmp.height)
                        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                        bmp.recycle()
                        MoodPainterEngine.extractPaletteFromArgbPixels(pixels, name = "Your Photo")
                    }
                }.getOrNull()
            }
            if (extracted != null) {
                photoPalette = extracted
                selected = extracted
            }
        }
    }

    val previewCalls = remember(selected, lights, covers, includeCovers) {
        MoodPainterEngine.buildRoomPaintCalls(selected, lights, covers, includeCovers = includeCovers)
    }
    val allPalettes = remember(photoPalette) {
        listOfNotNull(photoPalette) + MoodPainterEngine.PRESETS
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.56f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).clip(CircleShape).background(t.accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Palette, null, tint = t.accent, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Mood Painter · $roomName", style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Pick a vibe or extract a palette from any photo", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.height(14.dp))
                // Live gradient swatch banner for currently selected mood
                val c1 = Color(selected.primaryRgb[0], selected.primaryRgb[1], selected.primaryRgb[2])
                val c2 = Color(selected.accentRgb[0], selected.accentRgb[1], selected.accentRgb[2])
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(92.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Brush.horizontalGradient(listOf(c1, c2))),
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.10f), Color.Black.copy(alpha = 0.45f)))),
                    )
                    Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 112.dp, bottom = 12.dp)) {
                        Text(selected.name, style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${selected.kelvin}K · ${selected.brightnessPct}% · ${previewCalls.size} device${if (previewCalls.size == 1) "" else "s"}",
                            style = WcType.label.copy(fontSize = 10.5.sp),
                            color = Color.White.copy(alpha = 0.90f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.48f))
                            .clickable { photoPicker.launch("image/*") }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Image, null, tint = Color.White, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("From Photo", style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                    }
                }

                Spacer(Modifier.height(14.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    allPalettes.forEach { pal ->
                        val sel = pal.id == selected.id
                        val pCol = Color(pal.primaryRgb[0], pal.primaryRgb[1], pal.primaryRgb[2])
                        val aCol = Color(pal.accentRgb[0], pal.accentRgb[1], pal.accentRgb[2])
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (sel) t.accent.copy(alpha = 0.16f) else t.sunken)
                                .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(16.dp))
                                .clickable { selected = pal }
                                .padding(horizontal = 11.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(pCol, aCol))),
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(pal.name, style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text(pal.subtitle, style = WcType.label.copy(fontSize = 9.5.sp), color = t.inkMuted)
                            }
                        }
                    }
                }

                if (covers.isNotEmpty() && selected.coverPosition != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .clickable { includeCovers = !includeCovers }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Also adjust ${covers.size} blind${if (covers.size == 1) "" else "s"} to ${selected.coverPosition}%",
                            style = WcType.bodySm,
                            color = t.ink,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (includeCovers) "ON" else "OFF",
                            style = WcType.label.copy(fontWeight = FontWeight.Bold),
                            color = if (includeCovers) t.accent else t.inkDim,
                        )
                    }
                }

                if (previewCalls.isEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "No controllable lights or blinds available in $roomName right now.",
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = t.inkMuted,
                    )
                }

                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text("Cancel", maxLines = 1, softWrap = false) }
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .weight(1f, fill = false)
                            .clip(RoundedCornerShape(50))
                            .background(if (previewCalls.isNotEmpty()) t.accent else t.sunken)
                            .clickable(enabled = previewCalls.isNotEmpty()) {
                                onApply(selected, previewCalls)
                                onClose()
                            }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    ) {
                        Text(
                            "Paint $roomName",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = if (previewCalls.isNotEmpty()) Color.White else t.inkDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/* ========================================================================== */
/* #8B COMPOUND NATURAL CONCIERGE BATCH ACTION PLAN CARD                      */
/* ========================================================================== */

@Composable
fun CompoundActionPlanCard(
    plan: CompoundConciergeEngine.CompoundPlan,
    onRunAll: (CompoundConciergeEngine.CompoundPlan) -> Unit,
    onSaveAsFlow: ((CompoundConciergeEngine.CompoundPlan) -> Unit)? = null,
) {
    if (plan.steps.isEmpty()) return
    val t = LocalWc.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(t.accent.copy(alpha = if (t.dark) 0.14f else 0.09f))
            .border(1.dp, t.accent.copy(alpha = 0.36f), RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.AutoAwesome, null, tint = t.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                "COMPOUND ACTION PLAN · ${plan.steps.size} STEP${if (plan.steps.size == 1) "" else "S"}",
                style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold),
                color = t.accent,
                modifier = Modifier.weight(1f),
            )
            if (plan.whisperRecommended) {
                Spacer(Modifier.width(6.dp))
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(t.surface).padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.VolumeDown, null, tint = t.inkMuted, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("Whisper", style = WcType.label.copy(fontSize = 9.5.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            plan.steps.forEach { step ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.surface)
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        step.kindBadge,
                        style = WcType.label.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                        color = t.accent,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(t.accent.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(step.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(step.detail, style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        var savedFlow by remember(plan.rawQuery) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(t.accent)
                    .clickable { onRunAll(plan) }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    "Run All ${plan.steps.size} Actions",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onSaveAsFlow != null) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (savedFlow) Color(0xFF119B67).copy(alpha = 0.16f) else t.surface)
                        .border(1.dp, if (savedFlow) Color(0xFF119B67) else t.border, RoundedCornerShape(50))
                        .clickable(enabled = !savedFlow) {
                            onSaveAsFlow(plan)
                            savedFlow = true
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (savedFlow) "Saved ✓" else "Save Flow",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = if (savedFlow) Color(0xFF119B67) else t.ink,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

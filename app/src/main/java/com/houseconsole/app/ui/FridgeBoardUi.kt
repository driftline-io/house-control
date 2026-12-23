package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.FridgeBoardConfig
import com.houseconsole.app.core.FridgeSketchNote
import com.houseconsole.app.core.FridgeSketchStroke
import com.houseconsole.app.core.MealPlanEntry
import com.houseconsole.app.ha.Entity
import java.time.LocalDate

/* ========================================================================== */
/* #6 KITCHEN FRIDGE BOARD (DOODLE STICKIES + HA TODO SHOPPING + MEAL PLAN)   */
/* ========================================================================== */

private val FRIDGE_DAY_NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val STICKY_BG_PALETTE = listOf(0xFFFEF3C7L, 0xFFDBEAFEL, 0xFFFCE7F3L, 0xFFD1FAE5L)
private val INK_PALETTE = listOf(0xFF0F172AL, 0xFFDC2626L, 0xFF2563EBL, 0xFF059669L, 0xFF7C3AEDL)

/** Resolves the primary HA `todo.*` shopping/grocery list entity if available. */
fun resolveShoppingTodoEntity(board: FridgeBoardConfig, entities: Map<String, Entity>): Entity? {
    board.todoEntityId.takeIf { it.isNotBlank() }?.let { id ->
        entities[id]?.takeIf { it.available }?.let { return it }
    }
    val todos = entities.values.filter { it.domain == "todo" && it.available }
    return todos.firstOrNull {
        val low = "${it.id.lowercase()} ${it.name.lowercase()}"
        "shop" in low || "grocer" in low || "market" in low || "kitchen" in low
    } ?: todos.firstOrNull()
}

@Composable
fun KitchenFridgeBoardCard(
    board: FridgeBoardConfig,
    shoppingTodo: Entity?,
    shoppingItems: List<String>,
    authorName: String,
    todoCandidates: List<Entity> = emptyList(),
    onSelectTodoList: ((String) -> Unit)? = null,
    onAddSketch: (FridgeSketchNote) -> Unit,
    onDeleteSketch: (String) -> Unit,
    onAddShoppingItem: (String) -> Unit,
    onCompleteShoppingItem: (String) -> Unit,
    onSaveMeal: (MealPlanEntry) -> Unit,
) {
    val t = LocalWc.current
    var activeTab by remember { mutableIntStateOf(0) } // 0 = Sketches, 1 = Shopping, 2 = Meals
    var showSketchDialog by remember { mutableStateOf(false) }
    var editingMealDay by remember { mutableStateOf<Int?>(null) }
    var newItemText by remember { mutableStateOf("") }
    val homeZone = LocalHomeZone.current
    val todayDow = remember(homeZone) { LocalDate.now(homeZone).dayOfWeek.value } // 1..7

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "KITCHEN FRIDGE BOARD",
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
                    color = t.inkDim,
                )
                val todayMeal = board.meals.firstOrNull { it.dayOfWeek == todayDow }?.title?.takeIf { it.isNotBlank() }
                Text(
                    todayMeal?.let { "Tonight: $it" } ?: "Doodles, shopping list & weekly meals",
                    style = WcType.bodySm.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (activeTab == 0) {
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.accent.copy(alpha = 0.16f))
                        .border(1.dp, t.accent.copy(alpha = 0.4f), RoundedCornerShape(50))
                        .clickable { showSketchDialog = true }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Brush, null, tint = t.accent, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Sketch", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val tabs = listOf(
                Triple(0, "Doodles (${board.sketches.size})", Icons.Filled.Brush),
                Triple(1, "Shopping (${shoppingItems.size})", Icons.Filled.ShoppingCart),
                Triple(2, "Meals", Icons.Filled.Restaurant),
            )
            tabs.forEach { (idx, label, icon) ->
                val sel = activeTab == idx
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (sel) t.accent.copy(alpha = 0.18f) else t.sunken)
                        .border(1.dp, if (sel) t.accent.copy(alpha = 0.45f) else t.border, RoundedCornerShape(50))
                        .clickable { activeTab = idx }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, tint = if (sel) t.accent else t.inkMuted, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        label,
                        style = WcType.label.copy(fontSize = 11.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (sel) t.ink else t.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        when (activeTab) {
            0 -> {
                if (board.sketches.isEmpty()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(t.sunken)
                            .clickable { showSketchDialog = true }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Brush, null, tint = WcTokens.Amber, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Tap Sketch to leave a finger-drawn note or doodle on the family fridge board.",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                        )
                    }
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(board.sketches, key = { it.id }) { note ->
                            Box(
                                Modifier
                                    .width(148.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(note.bgHex))
                                    .border(1.dp, Color.Black.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                                    .padding(8.dp),
                            ) {
                                Column {
                                    SketchCanvasPreview(
                                        strokes = note.strokes,
                                        modifier = Modifier.fillMaxWidth().height(92.dp),
                                    )
                                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            note.caption.ifBlank { note.author.ifBlank { "Family" } },
                                            style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                            color = Color(0xFF232730),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Icon(
                                            Icons.Filled.DeleteOutline,
                                            "Delete sketch",
                                            tint = Color(0xFF63625D),
                                            modifier = Modifier.size(15.dp).clickable { onDeleteSketch(note.id) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                if (todoCandidates.size > 1 && onSelectTodoList != null) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        todoCandidates.forEach { todoOpt ->
                            val sel = shoppingTodo?.id == todoOpt.id
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (sel) t.accent.copy(alpha = 0.16f) else t.sunken)
                                    .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                    .clickable { onSelectTodoList(todoOpt.id) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(todoOpt.name, style = WcType.label.copy(fontSize = 11.sp), color = if (sel) t.accent else t.inkMuted, maxLines = 1)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (shoppingTodo == null) {
                    Text(
                        "No shopping list found in Home Assistant yet. Add the Local To-Do integration in HA to sync groceries here.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newItemText,
                            onValueChange = { newItemText = it },
                            placeholder = { Text("Add to ${shoppingTodo.name}…", style = WcType.bodySm, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                val trimmed = newItemText.trim()
                                if (trimmed.isNotEmpty()) {
                                    onAddShoppingItem(trimmed)
                                    newItemText = ""
                                }
                            }),
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(t.accent)
                                .clickable {
                                    val trimmed = newItemText.trim()
                                    if (trimmed.isNotEmpty()) {
                                        onAddShoppingItem(trimmed)
                                        newItemText = ""
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Add, "Add item", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                    if (shoppingItems.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Your shopping list is empty.", style = WcType.bodySm, color = t.inkMuted)
                    } else {
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            shoppingItems.take(8).forEach { itemName ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(t.sunken)
                                        .clickable { onCompleteShoppingItem(itemName) }
                                        .padding(horizontal = 11.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.RadioButtonUnchecked, null, tint = t.inkMuted, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(itemName, style = WcType.bodySm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }

            2 -> {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    (1..7).forEach { dow ->
                        val entry = board.meals.firstOrNull { it.dayOfWeek == dow }
                        val isToday = dow == todayDow
                        Column(
                            Modifier
                                .width(112.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isToday) t.accent.copy(alpha = 0.16f) else t.sunken)
                                .border(1.dp, if (isToday) t.accent.copy(alpha = 0.5f) else t.border, RoundedCornerShape(14.dp))
                                .clickable { editingMealDay = dow }
                                .padding(10.dp),
                        ) {
                            Text(
                                if (isToday) "${FRIDGE_DAY_NAMES[dow - 1]} · TODAY" else FRIDGE_DAY_NAMES[dow - 1].uppercase(),
                                style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                                color = if (isToday) t.accent else t.inkDim,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                entry?.title?.takeIf { it.isNotBlank() } ?: "Tap to plan",
                                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                color = if (entry?.title.isNullOrBlank()) t.inkDim else t.ink,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSketchDialog) {
        FridgeSketchDialog(
            authorName = authorName,
            onSave = { note -> onAddSketch(note) },
            onClose = { showSketchDialog = false },
        )
    }

    editingMealDay?.let { dow ->
        val existing = board.meals.firstOrNull { it.dayOfWeek == dow }
        var draft by remember(dow) { mutableStateOf(existing?.title.orEmpty()) }
        Dialog(onDismissRequest = { editingMealDay = null }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(t.surface)
                    .padding(18.dp),
            ) {
                Text("${FRIDGE_DAY_NAMES[dow - 1]} Dinner Plan", style = WcType.headlineSm, color = t.ink)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("e.g. Homemade Tacos") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { editingMealDay = null }) { Text("Cancel") }
                    TextButton(onClick = {
                        onSaveMeal(MealPlanEntry(dayOfWeek = dow, title = draft.trim()))
                        editingMealDay = null
                    }) { Text("Save", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

@Composable
fun SketchCanvasPreview(strokes: List<FridgeSketchStroke>, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        for (st in strokes) {
            val pts = st.points
            if (pts.size < 4) continue
            val path = Path().apply {
                moveTo(pts[0] * w, pts[1] * h)
                var i = 2
                while (i + 1 < pts.size) {
                    lineTo(pts[i] * w, pts[i + 1] * h)
                    i += 2
                }
            }
            drawPath(
                path = path,
                color = Color(st.colorHex),
                style = Stroke(width = (st.widthNorm * w).coerceIn(2f, 10f), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@Composable
fun FridgeSketchDialog(
    authorName: String,
    onSave: (FridgeSketchNote) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var bgHex by remember { mutableLongStateOf(STICKY_BG_PALETTE.first()) }
    var inkHex by remember { mutableLongStateOf(INK_PALETTE.first()) }
    var caption by remember { mutableStateOf("") }
    val strokes = remember { mutableStateListOf<FridgeSketchStroke>() }
    val activePoints = remember { mutableStateListOf<Float>() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.56f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 500.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Leave a Fridge Doodle", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                    Box(Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.45f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(bgHex))
                        .border(1.dp, Color.Black.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
                        .pointerInput(inkHex) {
                            detectDragGestures(
                                onDragStart = { off ->
                                    activePoints.clear()
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    activePoints += (off.x / w).coerceIn(0f, 1f)
                                    activePoints += (off.y / h).coerceIn(0f, 1f)
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val nx = (change.position.x / w).coerceIn(0f, 1f)
                                    val ny = (change.position.y / h).coerceIn(0f, 1f)
                                    // Simple spatial decimation to keep JSON compact (~300 bytes)
                                    val prevX = activePoints.getOrNull(activePoints.size - 2)
                                    val prevY = activePoints.getOrNull(activePoints.size - 1)
                                    if (prevX == null || prevY == null || kotlin.math.hypot((nx - prevX).toDouble(), (ny - prevY).toDouble()) >= 0.015) {
                                        if (activePoints.size < 220) {
                                            activePoints += nx
                                            activePoints += ny
                                        }
                                    }
                                },
                                onDragEnd = {
                                    if (activePoints.size >= 4) {
                                        strokes += FridgeSketchStroke(colorHex = inkHex, points = activePoints.toList())
                                    }
                                    activePoints.clear()
                                },
                                onDragCancel = { activePoints.clear() },
                            )
                        },
                ) {
                    val combined = if (activePoints.size >= 4) strokes + FridgeSketchStroke(colorHex = inkHex, points = activePoints.toList()) else strokes
                    SketchCanvasPreview(strokes = combined, modifier = Modifier.fillMaxSize())
                }

                Spacer(Modifier.height(10.dp))
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            INK_PALETTE.forEach { col ->
                                Box(
                                    Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(Color(col))
                                        .border(if (inkHex == col) 2.5.dp else 1.dp, if (inkHex == col) t.accent else Color.White.copy(alpha = 0.4f), CircleShape)
                                        .clickable { inkHex = col },
                                )
                            }
                        }
                        Icon(
                            Icons.Filled.Undo,
                            "Undo stroke",
                            tint = if (strokes.isNotEmpty()) t.ink else t.inkDim,
                            modifier = Modifier.size(22.dp).clickable(enabled = strokes.isNotEmpty()) { strokes.removeAt(strokes.lastIndex) },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        STICKY_BG_PALETTE.forEach { bg ->
                            Box(
                                Modifier
                                    .size(24.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(bg))
                                    .border(if (bgHex == bg) 2.dp else 1.dp, if (bgHex == bg) t.accent else Color.Black.copy(alpha = 0.18f), RoundedCornerShape(6.dp))
                                    .clickable { bgHex = bg },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = caption,
                    onValueChange = { caption = it.take(40) },
                    placeholder = { Text("Optional caption (e.g. Don't forget soccer!)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { strokes.clear() }) { Text("Clear") }
                    Row {
                        TextButton(onClick = onClose) { Text("Cancel") }
                        TextButton(
                            enabled = strokes.isNotEmpty(),
                            onClick = {
                                val note = FridgeSketchNote(
                                    id = "sk_${System.currentTimeMillis()}",
                                    author = authorName,
                                    bgHex = bgHex,
                                    caption = caption.trim(),
                                    strokes = strokes.toList(),
                                    createdAtMs = System.currentTimeMillis(),
                                )
                                onSave(note)
                                onClose()
                            },
                        ) { Text("Pin to Fridge", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}

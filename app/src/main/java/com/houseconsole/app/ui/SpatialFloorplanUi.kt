package com.houseconsole.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.FloorplanLayoutEngine
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.positioning.CalibrationProfile
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Persistent store for per-floor uploaded floorplan images and room pin coordinates. */
object FloorplanUploadStore {
    private const val PREFS = "floorplan_custom_pins"
    var revision by mutableIntStateOf(0)
        private set

    private fun safeFloorKey(floorName: String): String =
        floorName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "main" }

    fun imageFile(context: Context, floorName: String): File =
        File(File(context.filesDir, "floorplans"), "${safeFloorKey(floorName)}.png")

    fun hasCustomImage(context: Context, floorName: String): Boolean {
        @Suppress("UNUSED_VARIABLE")
        val rev = revision
        return imageFile(context, floorName).exists()
    }

    suspend fun saveFromUri(context: Context, floorName: String, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val target = imageFile(context, floorName)
        target.parentFile?.mkdirs()
        val decoded = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val maxDim = max(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (maxDim / sample > 1800) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull() ?: return@withContext false

        runCatching {
            FileOutputStream(target).use { out ->
                decoded.compress(Bitmap.CompressFormat.PNG, 92, out)
            }
            decoded.recycle()
        }.isSuccess.also { ok ->
            if (ok) withContext(Dispatchers.Main) { revision += 1 }
        }
    }

    fun clearFloor(context: Context, floorName: String) {
        runCatching { imageFile(context, floorName).delete() }
        revision += 1
    }

    fun getPin(context: Context, areaId: String): FloorplanLayoutEngine.FloorplanPin? {
        @Suppress("UNUSED_VARIABLE")
        val rev = revision
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("pin_$areaId", null) ?: return null
        val parts = raw.split(',')
        if (parts.size != 2) return null
        val x = parts[0].toFloatOrNull()?.coerceIn(0.05f, 0.95f) ?: return null
        val y = parts[1].toFloatOrNull()?.coerceIn(0.05f, 0.95f) ?: return null
        return FloorplanLayoutEngine.FloorplanPin(areaId, x, y)
    }

    fun setPin(context: Context, areaId: String, x: Float, y: Float) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("pin_$areaId", "${x.coerceIn(0.05f, 0.95f)},${y.coerceIn(0.05f, 0.95f)}")
            .apply()
        revision += 1
    }
}

/**
 * Interactive Architectural 2D Spatial Floorplan with custom user-uploaded floorplan support,
 * Thermal / Power / Presence / Wi-Fi RSSI overlays, and a 24-hour Time-Scrubber.
 */
@Composable
fun SpatialFloorplanView(
    summaries: List<AreaSummary>,
    config: AppConfig,
    entities: Map<String, Entity>,
    areas: List<Area>,
    areaOf: Map<String, String>,
    calibration: CalibrationProfile = CalibrationProfile(),
    detectedAreaId: String? = null,
    loadHistory: (suspend (List<String>, Long, Long) -> Map<String, List<kotlinx.serialization.json.JsonObject>>)? = null,
    onApplyHorizonHour: ((Double) -> Unit)? = null,
    onToggleGlareGuard: ((String) -> Unit)? = null,
    onSelectArea: (String) -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val homeZone = LocalHomeZone.current
    var overlay by remember { mutableStateOf(FloorplanLayoutEngine.FloorplanOverlay.STANDARD) }
    var rewindMode by remember { mutableStateOf(false) }
    var hoursAgo by remember { mutableIntStateOf(0) }
    var historyByEntity by remember { mutableStateOf<Map<String, List<com.houseconsole.app.core.HouseholdDFeatures.HistoryPoint>>>(emptyMap()) }
    var loadingHistory by remember { mutableStateOf(false) }
    var horizonHourOverride by remember { mutableStateOf<Double?>(null) }
    var pendingUploadFloor by remember { mutableStateOf<String?>(null) }
    var editingFloorName by remember { mutableStateOf<String?>(null) }
    var selectedPinAreaId by remember { mutableStateOf<String?>(null) }

    val nowZdt = remember(clockMinute(), homeZone, hoursAgo) {
        java.time.ZonedDateTime.now(homeZone).minusHours(hoursAgo.toLong())
    }
    val effectiveHourFloat = horizonHourOverride ?: (nowZdt.hour + nowZdt.minute / 60.0)
    val homeLat = remember(entities) { entities["zone.home"]?.double("latitude") ?: -33.87 }
    val energyNow = remember(entities, config) { com.houseconsole.app.core.EnergyNow(entities, config) }
    val calibratedPeakKw = remember(energyNow.solarKw, energyNow.pv1Kw, energyNow.pv2Kw) {
        val sp = ctx.getSharedPreferences("heliotwin_prefs", Context.MODE_PRIVATE)
        val live = energyNow.solarKw ?: 0.0
        val prev = sp.getFloat("peak_solar_kw", 6.0f).toDouble()
        if (live > prev) {
            sp.edit().putFloat("peak_solar_kw", live.toFloat()).apply()
            live
        } else {
            prev.coerceAtLeast(2.0)
        }
    }
    val skyTelemetry = remember(energyNow.solarKw, energyNow.pv1Kw, energyNow.pv2Kw, calibratedPeakKw, nowZdt.dayOfYear, effectiveHourFloat, homeLat) {
        com.houseconsole.app.core.HelioTwinEngine.skyTelemetry(
            solarKw = energyNow.solarKw,
            pv1Kw = energyNow.pv1Kw,
            pv2Kw = energyNow.pv2Kw,
            calibratedPeakKw = calibratedPeakKw,
            dayOfYear = nowZdt.dayOfYear,
            hourFloat = effectiveHourFloat,
            latDeg = homeLat,
        )
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val targetFloor = pendingUploadFloor
        pendingUploadFloor = null
        if (uri != null && targetFloor != null) {
            scope.launch {
                if (FloorplanUploadStore.saveFromUri(ctx, targetFloor, uri)) {
                    editingFloorName = targetFloor
                }
            }
        }
    }

    LaunchedEffect(rewindMode, loadHistory) {
        if (rewindMode && loadHistory != null && historyByEntity.isEmpty()) {
            loadingHistory = true
            try {
                val ids = areaOf.keys.filter { it.startsWith("light.") || it.startsWith("climate.") || it.startsWith("sensor.") || it.startsWith("binary_sensor.") }.take(80)
                if (ids.isNotEmpty()) {
                    val endMs = System.currentTimeMillis()
                    val raw = runCatching { loadHistory(ids, endMs - 86_400_000L, endMs) }.getOrDefault(emptyMap())
                    historyByEntity = com.houseconsole.app.core.HouseholdDFeatures.parseHistoryResponse(raw)
                }
            } finally {
                loadingHistory = false
            }
        }
    }
    val floors = remember(summaries, config, entities, areas, areaOf, overlay, calibration, rewindMode, hoursAgo, historyByEntity) {
        FloorplanLayoutEngine.buildFloorplans(
            summaries = summaries,
            config = config,
            entities = entities,
            areas = areas,
            areaOf = areaOf,
            overlay = overlay,
            calibration = calibration,
            hoursAgo = if (rewindMode) hoursAgo else 0,
            historyByEntity = historyByEntity,
        )
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Unified Instrument Bar: Overlay Segmented Track + Compact 24h Scrubber
        Column(
            Modifier
                .rise()
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(t.sunken)
                    .padding(3.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                FloorplanLayoutEngine.FloorplanOverlay.entries.forEach { mode ->
                    val sel = mode == overlay
                    val dotCol = overlayAccent(mode, t.accent)
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (sel) t.surface else Color.Transparent)
                            .clickable { overlay = mode }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (sel) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(dotCol))
                        }
                        Text(
                            mode.label,
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium),
                            color = if (sel) t.ink else t.inkMuted,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            FloorplanRewindBar(
                hasLoader = loadHistory != null, rewindMode = rewindMode, loadingHistory = loadingHistory,
                hasHistory = historyByEntity.isNotEmpty(), hoursAgo = hoursAgo,
                timeLabel = "%02d:%02d".format(java.util.Locale.US, nowZdt.hour, nowZdt.minute),
                accent = t.accent, track = t.border,
                onSetRewind = { on -> rewindMode = on; if (!on) hoursAgo = 0 },
                onHoursChange = { hoursAgo = it },
            )
            if (skyTelemetry.elevationDeg > 2.0) {
                val skyPct = (skyTelemetry.transmittance * 100.0).roundToInt()
                val skyLabel = if (skyTelemetry.isCloudyDip) {
                    "CLOUDY · $skyPct% SUN · +${skyTelemetry.cloudCompensationBoostPct}% indoor"
                } else {
                    "SOLAR SKY · $skyPct% SUN"
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MdiIcon("white-balance-sunny", if (skyTelemetry.isCloudyDip) t.inkMuted else t.lights, Modifier.size(13.dp))
                    Text(
                        skyLabel,
                        style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 0.9.sp, fontWeight = FontWeight.SemiBold),
                        color = if (skyTelemetry.isCloudyDip) t.inkMuted else t.lights,
                        modifier = Modifier.weight(1f),
                    )
                    if (onToggleGlareGuard != null && detectedAreaId != null) {
                        val guarded = detectedAreaId in config.entities.glareGuardedRoomIds
                        Text(
                            if (guarded) "Glare Guard ON" else "Pin Glare Guard",
                            style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold),
                            color = if (guarded) t.onLights else t.inkMuted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (guarded) t.lights else t.sunken)
                                .clickable { onToggleGlareGuard(detectedAreaId) }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            if (config.entities.horizonSunArcEnabled) {
                HorizonSunArcControl(
                    hourFloat = effectiveHourFloat,
                    onScrubHour = { h -> horizonHourOverride = h },
                    onCommitHour = { h ->
                        horizonHourOverride = null
                        onApplyHorizonHour?.invoke(h)
                    },
                )
            }
        }

        // Floorplan Grid (2 columns on wide screens, stacked on phone)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val twoCols = maxWidth >= 760.dp && floors.size >= 2
            val rowsOfFloors = if (twoCols) floors.chunked(2) else floors.map { listOf(it) }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                rowsOfFloors.forEach { floorRow ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        floorRow.forEach { floor ->
                            val uploadRev = FloorplanUploadStore.revision
                            var customBitmap by remember(floor.floorName, uploadRev) { mutableStateOf<ImageBitmap?>(null) }
                            LaunchedEffect(floor.floorName, uploadRev) {
                                customBitmap = withContext(Dispatchers.IO) {
                                    val file = FloorplanUploadStore.imageFile(ctx, floor.floorName)
                                    if (!file.exists()) null
                                    else runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
                                }
                            }
                            val isEditingFloor = editingFloorName == floor.floorName && customBitmap != null

                            Column(
                                Modifier
                                    .weight(1f)
                                    .rise()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(t.surface)
                                    .border(1.dp, t.border, RoundedCornerShape(20.dp))
                                    .padding(14.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            floor.floorName.uppercase(),
                                            style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.SemiBold),
                                            color = t.ink,
                                        )
                                        Text(
                                            "${floor.blocks.size} ${if (floor.blocks.size == 1) "zone" else "zones"}${if (customBitmap != null) " · Custom plan" else " · Auto blueprint"}",
                                            style = WcType.bodySm.copy(fontSize = 11.sp),
                                            color = t.inkMuted,
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        if (customBitmap != null) {
                                            BlueprintActionLink(
                                                label = if (isEditingFloor) "Done" else "Place Rooms",
                                                accent = if (isEditingFloor) t.accent else t.inkMuted,
                                                bg = if (isEditingFloor) t.accent.copy(alpha = 0.14f) else t.sunken,
                                            ) {
                                                if (isEditingFloor) {
                                                    editingFloorName = null
                                                    selectedPinAreaId = null
                                                } else {
                                                    editingFloorName = floor.floorName
                                                    selectedPinAreaId = floor.blocks.firstOrNull()?.areaId
                                                }
                                            }
                                            BlueprintActionLink(label = "Clear", accent = t.inkMuted, bg = t.sunken) {
                                                FloorplanUploadStore.clearFloor(ctx, floor.floorName)
                                                if (editingFloorName == floor.floorName) editingFloorName = null
                                            }
                                        }
                                        BlueprintActionLink(
                                            label = if (customBitmap != null) "Replace" else "Upload Plan",
                                            accent = t.accent,
                                            bg = t.accent.copy(alpha = 0.10f),
                                        ) {
                                            pendingUploadFloor = floor.floorName
                                            imagePicker.launch(arrayOf("image/*"))
                                        }
                                    }
                                }

                                Spacer(Modifier.height(10.dp))

                                val bmp = customBitmap
                                if (bmp != null) {
                                    CustomFloorplanCanvas(
                                        bitmap = bmp,
                                        floor = floor,
                                        overlay = overlay,
                                        isEditing = isEditingFloor,
                                        selectedAreaId = selectedPinAreaId,
                                        detectedAreaId = detectedAreaId,
                                        onSelectEditArea = { selectedPinAreaId = it },
                                        onPinPlace = { areaId, nx, ny ->
                                            FloorplanUploadStore.setPin(ctx, areaId, nx, ny)
                                        },
                                        onOpenArea = onSelectArea,
                                    )
                                } else {
                                    ArchitecturalFloorplanCanvas(
                                        floor = floor,
                                        overlay = overlay,
                                        detectedAreaId = detectedAreaId,
                                        sky = skyTelemetry,
                                        glareGuardedRoomIds = config.entities.glareGuardedRoomIds,
                                        onSelectArea = onSelectArea,
                                    )
                                }
                            }
                        }
                        if (twoCols && floorRow.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlueprintActionLink(label: String, accent: Color, bg: Color, onClick: () -> Unit) {
    Text(
        label,
        style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
        color = accent,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    )
}

@Composable
internal fun HairlineTimelineScrubber(
    hoursAgo: Int,
    accent: Color,
    track: Color,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    val fraction = ((24 - hoursAgo).toFloat() / 24f).coerceIn(0f, 1f)
    fun updateFromX(px: Float) {
        val frac = (px / widthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
        onChange((24 - (frac * 24f).roundToInt()).coerceIn(0, 24))
    }
    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(22.dp)
                .onSizeChanged { widthPx = it.width }
                .pointerInput(Unit) { detectTapGestures { updateFromX(it.x) } }
                .pointerInput(Unit) { detectDragGestures { change, _ -> change.consume(); updateFromX(change.position.x) } },
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val y = size.height / 2f
                drawLine(track, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
                drawLine(accent, Offset(0f, y), Offset(size.width * fraction, y), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
                for (h in listOf(0, 6, 12, 18, 24)) {
                    val tx = size.width * (h / 24f)
                    drawLine(track, Offset(tx, y - 4.dp.toPx()), Offset(tx, y + 4.dp.toPx()), strokeWidth = 1.dp.toPx())
                }
                val thumbX = size.width * fraction
                drawCircle(accent.copy(alpha = 0.22f), radius = 8.dp.toPx(), center = Offset(thumbX, y))
                drawCircle(accent, radius = 4.5.dp.toPx(), center = Offset(thumbX, y))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("-24h", style = WcType.label.copy(fontSize = 9.5.sp), color = LocalWc.current.inkDim)
            Text("-12h", style = WcType.label.copy(fontSize = 9.5.sp), color = LocalWc.current.inkDim)
            Text("-6h", style = WcType.label.copy(fontSize = 9.5.sp), color = LocalWc.current.inkDim)
            Text("Now", style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold), color = accent)
        }
    }
}

private fun overlayAccent(mode: FloorplanLayoutEngine.FloorplanOverlay, fallback: Color): Color = when (mode) {
    FloorplanLayoutEngine.FloorplanOverlay.STANDARD -> fallback
    FloorplanLayoutEngine.FloorplanOverlay.THERMAL -> Color(0xFFD93832)
    FloorplanLayoutEngine.FloorplanOverlay.POWER -> WcTokens.Amber
    FloorplanLayoutEngine.FloorplanOverlay.PRESENCE -> Color(0xFF119B67)
    FloorplanLayoutEngine.FloorplanOverlay.WIFI_RSSI -> Color(0xFF1684C4)
}

/** Crisp CAD-style architectural blueprint canvas with shared walls, door swings, windows, furniture, and compass. */
@Composable
private fun ArchitecturalFloorplanCanvas(
    floor: FloorplanLayoutEngine.FloorLayout,
    overlay: FloorplanLayoutEngine.FloorplanOverlay,
    detectedAreaId: String?,
    sky: com.houseconsole.app.core.HelioTwinEngine.SkyTelemetry,
    glareGuardedRoomIds: Set<String>,
    onSelectArea: (String) -> Unit,
) {
    val t = LocalWc.current
    val paperBg = if (t.dark) Color(0xFF0C121D) else Color(0xFFF6F3EC)
    val gridMinor = if (t.dark) Color(0xFF162133) else Color(0xFFE9E3D7)
    val gridMajor = if (t.dark) Color(0xFF1E2D45) else Color(0xFFDDD5C5)
    val wallColor = if (t.dark) Color(0xFFE6E8EB) else Color(0xFF232730)
    val partitionColor = if (t.dark) Color(0xFF8A8F98) else Color(0xFF383B42)
    val cadStroke = if (t.dark) Color(0xFF63625D).copy(alpha = 0.36f) else Color(0xFF52565E).copy(alpha = 0.24f)
    val windowPane = Color(0xFF1684C4)

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val baseH = when { floor.blocks.size <= 1 -> 132.dp; floor.blocks.size <= 2 -> 170.dp; floor.blocks.size <= 6 -> 240.dp; else -> 296.dp }
        val canvasHeight = if (maxWidth < 400.dp) (baseH * 0.85f).coerceAtLeast(120.dp) else baseH
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(canvasHeight).clip(RoundedCornerShape(14.dp)).background(paperBg).border(1.dp, gridMajor, RoundedCornerShape(14.dp)).padding(14.dp),
    ) {
        val cw = maxWidth
        val ch = maxHeight
        val density = LocalDensity.current

        Canvas(Modifier.fillMaxSize()) {
            // 1. Subtle drafting grid
            val stepMinor = 16.dp.toPx()
            val stepMajor = 64.dp.toPx()
            var gx = 0f
            while (gx <= size.width) {
                val isMajor = (gx / stepMajor).let { kotlin.math.abs(it - it.roundToInt()) < 0.05f }
                drawLine(if (isMajor) gridMajor else gridMinor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 0.7f)
                gx += stepMinor
            }
            var gy = 0f
            while (gy <= size.height) {
                val isMajor = (gy / stepMajor).let { kotlin.math.abs(it - it.roundToInt()) < 0.05f }
                drawLine(if (isMajor) gridMajor else gridMinor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 0.7f)
                gy += stepMinor
            }

            // 2. Room fills, radial heatmaps & architectural furniture silhouettes
            floor.blocks.forEach { room ->
                val left = size.width * room.x
                val top = size.height * room.y
                val w = size.width * room.w
                val h = size.height * room.h
                val rect = Rect(left, top, left + w, top + h)

                // Base floor material tint
                val materialTint = when (room.archetype) {
                    FloorplanLayoutEngine.RoomArchetype.OUTDOORS -> if (t.dark) Color(0xFF0F2933) else Color(0xFFE1F2F4)
                    FloorplanLayoutEngine.RoomArchetype.GARAGE -> if (t.dark) Color(0xFF141B26) else Color(0xFFEBEAE4)
                    FloorplanLayoutEngine.RoomArchetype.BATHROOM,
                    FloorplanLayoutEngine.RoomArchetype.KITCHEN -> if (t.dark) Color(0xFF111927) else Color(0xFFF0EFEA)
                    else -> if (t.dark) Color(0xFF131B2A) else Color(0xFFFBF9F4)
                }
                drawRect(materialTint, topLeft = rect.topLeft, size = rect.size)

                // Radial live overlay glow
                val glowCol = when (overlay) {
                    FloorplanLayoutEngine.FloorplanOverlay.STANDARD ->
                        if (room.lightsOn > 0) WcTokens.Amber.copy(alpha = 0.22f + 0.16f * room.heatFraction) else Color.Transparent
                    FloorplanLayoutEngine.FloorplanOverlay.THERMAL ->
                        lerp(Color(0xFF1684C4), Color(0xFFD93832), room.heatFraction).copy(alpha = if (t.dark) 0.36f else 0.26f)
                    FloorplanLayoutEngine.FloorplanOverlay.POWER ->
                        if (room.heatFraction > 0.04f) WcTokens.Amber.copy(alpha = 0.14f + 0.30f * room.heatFraction) else Color.Transparent
                    FloorplanLayoutEngine.FloorplanOverlay.PRESENCE ->
                        if (room.occupied) Color(0xFF119B67).copy(alpha = 0.30f) else Color.Transparent
                    FloorplanLayoutEngine.FloorplanOverlay.WIFI_RSSI ->
                        lerp(Color(0xFFD93832), Color(0xFF1684C4), room.heatFraction).copy(alpha = if (t.dark) 0.34f else 0.24f)
                }
                if (glowCol.alpha > 0.01f) {
                    drawRect(
                        Brush.radialGradient(
                            colors = listOf(glowCol, glowCol.copy(alpha = glowCol.alpha * 0.28f)),
                            center = rect.center,
                            radius = max(w, h) * 0.65f,
                        ),
                        topLeft = rect.topLeft,
                        size = rect.size,
                    )
                }

                clipRect(left + 3f, top + 3f, left + w - 3f, top + h - 3f) {
                    drawRoomFurnitureCad(room.archetype, rect, cadStroke, if (t.dark) Color(0xFF1684C4).copy(alpha = 0.18f) else Color(0xFF1272AC).copy(alpha = 0.16f))
                }

                // Active location outline highlight
                if (detectedAreaId == room.areaId) {
                    drawRect(t.accent, topLeft = rect.topLeft, size = rect.size, style = Stroke(width = 2.5.dp.toPx()))
                }
            }

            // 2b. HelioTwin live analytical window sun-shafts (faded by rooftop PV sky transmittance)
            if (sky.elevationDeg > 2.0 && sky.transmittance > 0.05) {
                val shafts = com.houseconsole.app.core.HelioTwinEngine.computeWindowSunShafts(
                    blocks = floor.blocks,
                    sky = sky,
                    glareGuardedRoomIds = glareGuardedRoomIds,
                )
                shafts.forEach { shaft ->
                    if (shaft.quad.size == 4) {
                        val poly = Path().apply {
                            moveTo(shaft.quad[0].first * size.width, shaft.quad[0].second * size.height)
                            lineTo(shaft.quad[1].first * size.width, shaft.quad[1].second * size.height)
                            lineTo(shaft.quad[2].first * size.width, shaft.quad[2].second * size.height)
                            lineTo(shaft.quad[3].first * size.width, shaft.quad[3].second * size.height)
                            close()
                        }
                        val beamCol = if (shaft.isGlareGuarded) Color(0xFFDF840C) else Color(0xFFF2AE30)
                        drawPath(poly, color = beamCol.copy(alpha = (0.10f + 0.24f * shaft.intensity).coerceAtMost(0.38f)))
                    }
                }
            }

            // 3. Interior partition walls (2dp) + doorway gaps + swing arcs
            val partStroke = 2.dp.toPx()
            val outerStroke = 3.5.dp.toPx()
            val thinStroke = 1.dp.toPx()
            val dashDoor = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))

            floor.blocks.forEach { room ->
                val l = size.width * room.x
                val tp = size.height * room.y
                val w = size.width * room.w
                val h = size.height * room.h
                drawRect(partitionColor, topLeft = Offset(l, tp), size = Size(w, h), style = Stroke(width = partStroke))

                // Doors: erase wall segment + draw door leaf + 90-degree swing arc
                room.doors.forEach { door ->
                    val doorLen = min(20.dp.toPx(), min(w, h) * 0.32f)
                    when (door.edge) {
                        FloorplanLayoutEngine.WallEdge.TOP -> {
                            val x0 = l + w * door.pos - doorLen / 2f
                            drawLine(paperBg, Offset(x0, tp), Offset(x0 + doorLen, tp), strokeWidth = partStroke + 3f)
                            drawLine(wallColor, Offset(x0, tp), Offset(x0, tp + doorLen), strokeWidth = 1.3.dp.toPx())
                            drawArc(partitionColor.copy(alpha = 0.65f), 0f, 90f, false, Offset(x0 - doorLen, tp - doorLen), Size(doorLen * 2f, doorLen * 2f), style = Stroke(width = thinStroke, pathEffect = dashDoor))
                        }
                        FloorplanLayoutEngine.WallEdge.LEFT -> {
                            val y0 = tp + h * door.pos - doorLen / 2f
                            drawLine(paperBg, Offset(l, y0), Offset(l, y0 + doorLen), strokeWidth = partStroke + 3f)
                            drawLine(wallColor, Offset(l, y0), Offset(l + doorLen, y0), strokeWidth = 1.3.dp.toPx())
                            drawArc(partitionColor.copy(alpha = 0.65f), 0f, 90f, false, Offset(l - doorLen, y0 - doorLen), Size(doorLen * 2f, doorLen * 2f), style = Stroke(width = thinStroke, pathEffect = dashDoor))
                        }
                        FloorplanLayoutEngine.WallEdge.BOTTOM -> {
                            val x0 = l + w * door.pos - doorLen / 2f; val y = tp + h
                            drawLine(paperBg, Offset(x0, y), Offset(x0 + doorLen, y), strokeWidth = partStroke + 3f)
                            drawLine(wallColor, Offset(x0, y), Offset(x0, y - doorLen), strokeWidth = 1.3.dp.toPx())
                            drawArc(partitionColor.copy(alpha = 0.65f), 270f, 90f, false, Offset(x0 - doorLen, y - doorLen), Size(doorLen * 2f, doorLen * 2f), style = Stroke(width = thinStroke, pathEffect = dashDoor))
                        }
                        FloorplanLayoutEngine.WallEdge.RIGHT -> {
                            val x = l + w; val y0 = tp + h * door.pos - doorLen / 2f
                            drawLine(paperBg, Offset(x, y0), Offset(x, y0 + doorLen), strokeWidth = partStroke + 3f)
                            drawLine(wallColor, Offset(x, y0), Offset(x - doorLen, y0), strokeWidth = 1.3.dp.toPx())
                            drawArc(partitionColor.copy(alpha = 0.65f), 90f, 90f, false, Offset(x - doorLen, y0 - doorLen), Size(doorLen * 2f, doorLen * 2f), style = Stroke(width = thinStroke, pathEffect = dashDoor))
                        }
                    }
                }
            }

            // 4. Crisp outer building perimeter wall (3.5dp) + double-line windows
            drawRect(wallColor, topLeft = Offset.Zero, size = size, style = Stroke(width = outerStroke))
            floor.blocks.forEach { room ->
                val l = size.width * room.x
                val tp = size.height * room.y
                val w = size.width * room.w
                val h = size.height * room.h
                room.windows.forEach { win ->
                    when (win.edge) {
                        FloorplanLayoutEngine.WallEdge.TOP -> {
                            val span = w * win.span
                            val x0 = l + w * win.pos - span / 2f
                            drawLine(paperBg, Offset(x0, 0f), Offset(x0 + span, 0f), strokeWidth = outerStroke + 2f)
                            drawLine(windowPane, Offset(x0, -1f), Offset(x0 + span, -1f), strokeWidth = 1.3.dp.toPx())
                            drawLine(windowPane, Offset(x0, 2f), Offset(x0 + span, 2f), strokeWidth = 1.3.dp.toPx())
                        }
                        FloorplanLayoutEngine.WallEdge.BOTTOM -> {
                            val span = w * win.span
                            val x0 = l + w * win.pos - span / 2f
                            val y = size.height
                            drawLine(paperBg, Offset(x0, y), Offset(x0 + span, y), strokeWidth = outerStroke + 2f)
                            drawLine(windowPane, Offset(x0, y - 1f), Offset(x0 + span, y - 1f), strokeWidth = 1.3.dp.toPx())
                            drawLine(windowPane, Offset(x0, y + 2f), Offset(x0 + span, y + 2f), strokeWidth = 1.3.dp.toPx())
                        }
                        FloorplanLayoutEngine.WallEdge.LEFT -> {
                            val span = h * win.span
                            val y0 = tp + h * win.pos - span / 2f
                            drawLine(paperBg, Offset(0f, y0), Offset(0f, y0 + span), strokeWidth = outerStroke + 2f)
                            drawLine(windowPane, Offset(-1f, y0), Offset(-1f, y0 + span), strokeWidth = 1.3.dp.toPx())
                            drawLine(windowPane, Offset(2f, y0), Offset(2f, y0 + span), strokeWidth = 1.3.dp.toPx())
                        }
                        FloorplanLayoutEngine.WallEdge.RIGHT -> {
                            val span = h * win.span
                            val y0 = tp + h * win.pos - span / 2f
                            val x = size.width
                            drawLine(paperBg, Offset(x, y0), Offset(x, y0 + span), strokeWidth = outerStroke + 2f)
                            drawLine(windowPane, Offset(x - 1f, y0), Offset(x - 1f, y0 + span), strokeWidth = 1.3.dp.toPx())
                            drawLine(windowPane, Offset(x + 2f, y0), Offset(x + 2f, y0 + span), strokeWidth = 1.3.dp.toPx())
                        }
                    }
                }
            }
        }

        // 5. Interactive room overlays & clean editorial typography
        floor.blocks.forEach { room ->
            val rx = cw * room.x
            val ry = ch * room.y
            val rw = cw * room.w
            val rh = ch * room.h
            val compact = rh < 60.dp || rw < 90.dp
            Box(
                Modifier
                    .offset(x = rx, y = ry)
                    .width(rw)
                    .height(rh)
                    .clickable { onSelectArea(room.areaId) }
                    .padding(horizontal = 9.dp, vertical = 7.dp),
            ) {
                Column(Modifier.align(Alignment.TopStart)) {
                    Text(
                        room.name,
                        style = WcType.bodySm.copy(fontSize = if (compact) 10.5.sp else 12.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!compact && room.watts >= 15.0 && overlay == FloorplanLayoutEngine.FloorplanOverlay.STANDARD) {
                        Text(
                            if (room.watts >= 1000) "${String.format(java.util.Locale.US, "%.1f", room.watts / 1000.0)} kW" else "${room.watts.roundToInt()} W",
                            style = WcType.label.copy(fontSize = 9.5.sp),
                            color = t.inkMuted,
                        )
                    }
                }
                Row(
                    Modifier
                        .align(if (compact) Alignment.BottomEnd else Alignment.BottomStart)
                        .clip(RoundedCornerShape(6.dp))
                        .background(paperBg.copy(alpha = 0.84f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (detectedAreaId == room.areaId) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(t.accent))
                    } else if (room.lightsOn > 0) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(WcTokens.Amber))
                    }
                    Text(
                        room.badgeText,
                        style = WcType.bodySm.copy(fontSize = if (compact) 10.sp else 11.sp, fontWeight = FontWeight.SemiBold),
                        color = if (room.occupied || room.lightsOn > 0) t.ink else t.inkMuted,
                        maxLines = 1,
                    )
                }
            }
        }
        }
    }
}

private fun DrawScope.drawRoomFurnitureCad(
    archetype: FloorplanLayoutEngine.RoomArchetype,
    rect: Rect,
    strokeColor: Color,
    poolColor: Color,
) {
    val s = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val l = rect.left + rect.width * 0.10f
    val tp = rect.top + rect.height * 0.12f
    val w = rect.width * 0.80f
    val h = rect.height * 0.76f
    if (w < 28f || h < 24f) return

    when (archetype) {
        FloorplanLayoutEngine.RoomArchetype.KITCHEN -> {
            // Top L-counter + island
            drawRect(strokeColor, Offset(l, tp), Size(w * 0.58f, h * 0.18f), style = s)
            drawRect(strokeColor, Offset(l, tp), Size(w * 0.16f, h * 0.62f), style = s)
            val ix = l + w * 0.34f
            val iy = tp + h * 0.36f
            drawRoundRect(strokeColor, Offset(ix, iy), Size(w * 0.42f, h * 0.24f), CornerRadius(4f, 4f), style = s)
            // Hob rings
            val rx = l + w * 0.34f
            val ry = tp + h * 0.09f
            drawCircle(strokeColor, 3.dp.toPx(), Offset(rx, ry), style = s)
            drawCircle(strokeColor, 3.dp.toPx(), Offset(rx + 9.dp.toPx(), ry), style = s)
        }
        FloorplanLayoutEngine.RoomArchetype.LIVING -> {
            // Area rug + L-sofa + coffee table
            drawRect(strokeColor.copy(alpha = strokeColor.alpha * 0.6f), Offset(l + w * 0.25f, tp + h * 0.22f), Size(w * 0.50f, h * 0.52f), style = s)
            drawRoundRect(strokeColor, Offset(l + w * 0.30f, tp + h * 0.62f), Size(w * 0.42f, h * 0.16f), CornerRadius(4f, 4f), style = s)
            drawRoundRect(strokeColor, Offset(l + w * 0.58f, tp + h * 0.34f), Size(w * 0.14f, h * 0.44f), CornerRadius(4f, 4f), style = s)
            drawRoundRect(strokeColor, Offset(l + w * 0.36f, tp + h * 0.38f), Size(w * 0.16f, h * 0.14f), CornerRadius(3f, 3f), style = s)
        }
        FloorplanLayoutEngine.RoomArchetype.BEDROOM -> {
            // Bed centered + 2 pillows + 2 nightstands
            val bw = min(w * 0.46f, h * 0.65f)
            val bh = h * 0.60f
            val bx = rect.center.x - bw / 2f
            val by = tp + h * 0.14f
            drawRoundRect(strokeColor, Offset(bx, by), Size(bw, bh), CornerRadius(4f, 4f), style = s)
            drawRoundRect(strokeColor, Offset(bx + bw * 0.12f, by + bh * 0.08f), Size(bw * 0.32f, bh * 0.18f), CornerRadius(2f, 2f), style = s)
            drawRoundRect(strokeColor, Offset(bx + bw * 0.56f, by + bh * 0.08f), Size(bw * 0.32f, bh * 0.18f), CornerRadius(2f, 2f), style = s)
            val ns = min(w * 0.11f, 14.dp.toPx())
            drawRect(strokeColor, Offset(bx - ns - 4f, by), Size(ns, ns), style = s)
            drawRect(strokeColor, Offset(bx + bw + 4f, by), Size(ns, ns), style = s)
        }
        FloorplanLayoutEngine.RoomArchetype.STUDY -> {
            drawRoundRect(strokeColor, Offset(l + w * 0.25f, tp + h * 0.20f), Size(w * 0.50f, h * 0.20f), CornerRadius(3f, 3f), style = s)
            drawCircle(strokeColor, min(w, h) * 0.11f, Offset(rect.center.x, tp + h * 0.54f), style = s)
        }
        FloorplanLayoutEngine.RoomArchetype.BATHROOM -> {
            drawRect(strokeColor, Offset(l + w * 0.55f, tp + h * 0.12f), Size(w * 0.35f, h * 0.72f), style = s)
            drawOval(strokeColor, Offset(l + w * 0.12f, tp + h * 0.16f), Size(w * 0.26f, h * 0.20f), style = s)
        }
        FloorplanLayoutEngine.RoomArchetype.GARAGE -> {
            val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))
            drawRoundRect(
                strokeColor,
                Offset(l + w * 0.16f, tp + h * 0.15f),
                Size(w * 0.68f, h * 0.68f),
                CornerRadius(10f, 10f),
                style = Stroke(width = 1.1.dp.toPx(), pathEffect = dash),
            )
        }
        FloorplanLayoutEngine.RoomArchetype.OUTDOORS -> {
            // Pool rectangle + soft ripple lines + deck lines
            val pw = w * 0.44f
            val ph = h * 0.68f
            val px = l + w * 0.48f
            val py = tp + h * 0.16f
            drawRoundRect(poolColor, Offset(px, py), Size(pw, ph), CornerRadius(6f, 6f))
            drawRoundRect(strokeColor, Offset(px, py), Size(pw, ph), CornerRadius(6f, 6f), style = s)
            for (k in 0..3) {
                val dx = l + w * (0.06f + k * 0.09f)
                drawLine(strokeColor.copy(alpha = strokeColor.alpha * 0.6f), Offset(dx, tp + h * 0.15f), Offset(dx, tp + h * 0.85f), strokeWidth = 0.8.dp.toPx())
            }
        }
        else -> Unit
    }
}

/** Interactive user-uploaded floorplan image with live radial heatmap beacons & drag/tap room placement. */
@Composable
private fun CustomFloorplanCanvas(
    bitmap: ImageBitmap,
    floor: FloorplanLayoutEngine.FloorLayout,
    overlay: FloorplanLayoutEngine.FloorplanOverlay,
    isEditing: Boolean,
    selectedAreaId: String?,
    detectedAreaId: String?,
    onSelectEditArea: (String) -> Unit,
    onPinPlace: (String, Float, Float) -> Unit,
    onOpenArea: (String) -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val aspect = (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.65f, 2.2f)
    val pins = remember(floor.blocks, FloorplanUploadStore.revision) {
        floor.blocks.mapNotNull { b -> FloorplanUploadStore.getPin(ctx, b.areaId)?.let { b to it } }
    }
    val pinnedIds = remember(pins) { pins.map { it.first.areaId }.toSet() }
    val unpinned = remember(floor.blocks, pinnedIds) { floor.blocks.filter { it.areaId !in pinnedIds } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (isEditing) {
            Text(
                "Tap a room below, then tap its spot on your floorplan:",
                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                color = t.accent,
            )
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                floor.blocks.forEach { b ->
                    val sel = b.areaId == selectedAreaId
                    val placed = b.areaId in pinnedIds
                    Text(
                        "${if (placed) "✓ " else ""}${b.name}",
                        style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        color = if (sel) Color.White else if (placed) t.ink else t.inkMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (sel) t.accent else t.sunken)
                            .clickable { onSelectEditArea(b.areaId) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }

        var boxSize by remember { mutableStateOf(IntSize(1, 1)) }
        fun fitRect(w: Float, h: Float): Rect {
            val bw = bitmap.width.coerceAtLeast(1).toFloat(); val bh = bitmap.height.coerceAtLeast(1).toFloat()
            val sc = min(w / bw, h / bh); val dw = bw * sc; val dh = bh * sc
            val ox = (w - dw) / 2f; val oy = (h - dh) / 2f
            return Rect(ox, oy, ox + dw, oy + dh)
        }
        Box(
            Modifier
                .fillMaxWidth().aspectRatio(aspect).clip(RoundedCornerShape(14.dp))
                .background(if (t.dark) Color(0xFF0C121D) else Color(0xFFF6F3EC))
                .border(1.dp, if (isEditing) t.accent else t.border, RoundedCornerShape(14.dp))
                .onSizeChanged { boxSize = it }
                .pointerInput(isEditing, selectedAreaId, boxSize) {
                    if (isEditing && selectedAreaId != null) {
                        detectTapGestures { offset ->
                            val r = fitRect(boxSize.width.toFloat(), boxSize.height.toFloat())
                            val nx = ((offset.x - r.left) / r.width.coerceAtLeast(1f)).coerceIn(0.05f, 0.95f)
                            val ny = ((offset.y - r.top) / r.height.coerceAtLeast(1f)).coerceIn(0.05f, 0.95f)
                            onPinPlace(selectedAreaId, nx, ny)
                        }
                    }
                },
        ) {
            Image(bitmap = bitmap, contentDescription = "${floor.floorName} uploaded floorplan", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) {
                val r = fitRect(size.width, size.height)
                pins.forEach { (room, pin) ->
                    val glowCol = when (overlay) {
                        FloorplanLayoutEngine.FloorplanOverlay.STANDARD -> if (room.lightsOn > 0) WcTokens.Amber.copy(alpha = 0.36f) else Color.Transparent
                        FloorplanLayoutEngine.FloorplanOverlay.THERMAL -> lerp(Color(0xFF1684C4), Color(0xFFD93832), room.heatFraction).copy(alpha = 0.42f)
                        FloorplanLayoutEngine.FloorplanOverlay.POWER -> if (room.heatFraction > 0.04f) WcTokens.Amber.copy(alpha = 0.24f + 0.28f * room.heatFraction) else Color.Transparent
                        FloorplanLayoutEngine.FloorplanOverlay.PRESENCE -> if (room.occupied) Color(0xFF119B67).copy(alpha = 0.40f) else Color.Transparent
                        FloorplanLayoutEngine.FloorplanOverlay.WIFI_RSSI -> lerp(Color(0xFFD93832), Color(0xFF1684C4), room.heatFraction).copy(alpha = 0.40f)
                    }
                    if (glowCol.alpha > 0.01f) {
                        val cx = r.left + r.width * pin.x; val cy = r.top + r.height * pin.y
                        val rad = min(r.width, r.height) * 0.19f
                        drawCircle(Brush.radialGradient(listOf(glowCol, Color.Transparent), center = Offset(cx, cy), radius = rad), radius = rad, center = Offset(cx, cy))
                    }
                }
            }
            val rBox = fitRect(boxSize.width.toFloat(), boxSize.height.toFloat())
            pins.forEach { (room, pin) ->
                val isHere = detectedAreaId == room.areaId
                val px = (rBox.left + rBox.width * pin.x).roundToInt()
                val py = (rBox.top + rBox.height * pin.y).roundToInt()
                Row(
                    Modifier
                        .offset { IntOffset((px - 44).coerceIn(4, (boxSize.width - 110).coerceAtLeast(4)), (py - 16).coerceIn(4, (boxSize.height - 32).coerceAtLeast(4))) }
                        .clip(RoundedCornerShape(10.dp))
                        .background(t.surface.copy(alpha = 0.92f))
                        .border(1.dp, if (isHere) t.accent else t.border, RoundedCornerShape(10.dp))
                        .clickable {
                            if (isEditing) onSelectEditArea(room.areaId) else onOpenArea(room.areaId)
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (isHere || room.lightsOn > 0) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(if (isHere) t.accent else WcTokens.Amber))
                    }
                    Text(
                        "${room.name} · ${room.badgeText}",
                        style = WcType.bodySm.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                    )
                }
            }
        }

        if (!isEditing && unpinned.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                unpinned.forEach { room ->
                    Text(
                        "${room.name} · ${room.badgeText}",
                        style = WcType.bodySm.copy(fontSize = 11.sp),
                        color = t.inkMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(t.sunken)
                            .clickable { onOpenArea(room.areaId) }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

package com.houseconsole.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.EvConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import androidx.core.graphics.scale

@Composable
internal fun VehiclePhotoEditorDialog(
    vehicle: VehicleSnapshot,
    imageLoader: (suspend (String) -> ByteArray)?,
    onUpload: (suspend (fileName: String, bytes: ByteArray) -> String)?,
    onDeleteImage: ((String) -> Unit)? = null,
    onSave: (EvConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember(vehicle.config) { mutableStateOf(vehicle.config.name.ifBlank { vehicle.name }) }
    var subtitle by remember(vehicle.config) { mutableStateOf(vehicle.config.subtitle) }
    var parkedUrl by remember(vehicle.config) { mutableStateOf(vehicle.config.imageUrl) }
    var drivingUrl by remember(vehicle.config) { mutableStateOf(vehicle.config.drivingImageUrl) }
    var chargingUrl by remember(vehicle.config) { mutableStateOf(vehicle.config.chargingImageUrl) }
    var topDownUrl by remember(vehicle.config) { mutableStateOf(vehicle.config.topDownImageUrl) }
    var uploadTarget by remember { mutableStateOf("parked") }
    var uploading by remember { mutableStateOf(false) }
    var uploadStatus by remember { mutableStateOf<String?>(null) }
    var uploadError by remember { mutableStateOf(false) }
    val sessionUploaded = remember(vehicle.config) { mutableStateListOf<String>() }

    fun dismissAndCleanup() {
        sessionUploaded.forEach { onDeleteImage?.invoke(it) }
        sessionUploaded.clear()
        onDismiss()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        uploading = true
        uploadStatus = null
        uploadError = false
        scope.launch {
            val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "vehicle" }
            val fileName = "vehicle_${slug}_${uploadTarget}_${System.currentTimeMillis() % 100_000}.jpg"
            val bytesResult = runCatching { withContext(Dispatchers.IO) { compressImageUri(ctx, uri) } }
            val bytes = bytesResult.getOrNull()
            if (bytes == null) {
                uploading = false; uploadError = true
                uploadStatus = bytesResult.exceptionOrNull()?.message ?: "Could not read selected image"
                return@launch
            }
            if (onUpload == null) {
                uploading = false; uploadError = true
                uploadStatus = "Home Assistant upload unavailable"
                return@launch
            }
            val uploadResult = runCatching { onUpload(fileName, bytes) }
            val uploadedUri = uploadResult.getOrNull()
            uploading = false
            if (uploadedUri != null) {
                sessionUploaded += uploadedUri
                when (uploadTarget) {
                    "driving" -> drivingUrl = uploadedUri
                    "charging" -> chargingUrl = uploadedUri
                    "topdown" -> topDownUrl = uploadedUri
                    else -> parkedUrl = uploadedUri
                }
                uploadError = false
                uploadStatus = "Uploaded to Home Assistant — tap Save to sync to all devices"
            } else {
                uploadError = true
                uploadStatus = "Upload to Home Assistant failed (${uploadResult.exceptionOrNull()?.message?.take(80) ?: "check connection"}). Please retry."
            }
        }
    }

    Dialog(onDismissRequest = ::dismissAndCleanup, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .widthIn(max = 560.dp)
                .heightIn(max = 760.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(26.dp))
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Vehicle Photos & Info", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = ::dismissAndCleanup), contentAlignment = Alignment.Center) {
                    MdiIcon("close", t.inkMuted, Modifier.size(16.dp))
                }
            }
            Text(
                "Uploaded photos are stored in Home Assistant and synced live to every connected tablet & phone. The Cars tab switches automatically between Parked, Driving, and Charging.",
                style = WcType.bodySm, color = t.inkMuted,
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Vehicle Name") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(value = subtitle, onValueChange = { subtitle = it }, label = { Text("Model / Trim") }, singleLine = true, modifier = Modifier.weight(1f))
            }

            VehicleStatePhotoSlot("Parked / Default", "Shown when parked or asleep", VehicleMotionState.PARKED_HOME, parkedUrl, imageLoader, uploading && uploadTarget == "parked", { parkedUrl = it }, { uploadTarget = "parked"; picker.launch("image/*") }, { parkedUrl = "" })
            VehicleStatePhotoSlot("Driving", "Shown automatically while moving", VehicleMotionState.DRIVING, drivingUrl, imageLoader, uploading && uploadTarget == "driving", { drivingUrl = it }, { uploadTarget = "driving"; picker.launch("image/*") }, { drivingUrl = "" })
            VehicleStatePhotoSlot("Charging", "Shown automatically while plugged in & charging", VehicleMotionState.CHARGING, chargingUrl, imageLoader, uploading && uploadTarget == "charging", { chargingUrl = it }, { uploadTarget = "charging"; picker.launch("image/*") }, { chargingUrl = "" })
            VehicleStatePhotoSlot("Top-Down (Tires & Doors)", "Overhead bird's-eye render shown in Doors, Windows & Tires", VehicleMotionState.PARKED_HOME, topDownUrl, imageLoader, uploading && uploadTarget == "topdown", { topDownUrl = it }, { uploadTarget = "topdown"; picker.launch("image/*") }, { topDownUrl = "" }, portrait = true)

            val hasLocalFileUrl = listOf(parkedUrl, drivingUrl, chargingUrl, topDownUrl).any { it.trim().startsWith("file://", ignoreCase = true) }
            if (hasLocalFileUrl) {
                Text("Local file:// paths cannot sync to other devices — use Choose photo or a Home Assistant / https:// URL.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = Color(0xFFDF840C))
            }
            if (uploading) Text("Uploading photo to Home Assistant…", style = WcType.bodySm, color = t.accent)
            uploadStatus?.let { msg ->
                Text(msg, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (uploadError) Color(0xFFD93832) else t.inkMuted)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(Modifier.clip(RoundedCornerShape(50)).clickable(onClick = ::dismissAndCleanup).padding(horizontal = 14.dp, vertical = 9.dp)) {
                    Text("Cancel", style = WcType.bodySm, color = t.inkMuted)
                }
                Spacer(Modifier.width(8.dp))
                val canSave = !uploading && !hasLocalFileUrl
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(if (canSave) t.accent else t.accent.copy(alpha = 0.4f))
                        .clickable(enabled = canSave) {
                            val nextParked = parkedUrl.trim(); val nextDriving = drivingUrl.trim()
                            val nextCharging = chargingUrl.trim(); val nextTopDown = topDownUrl.trim()
                            val kept = setOf(nextParked, nextDriving, nextCharging, nextTopDown).filter { it.isNotBlank() }.toSet()
                            val previous = setOf(vehicle.config.imageUrl.trim(), vehicle.config.drivingImageUrl.trim(), vehicle.config.chargingImageUrl.trim(), vehicle.config.topDownImageUrl.trim()).filter { it.isNotBlank() }
                            (previous + sessionUploaded).distinct().filter { it !in kept }.forEach { onDeleteImage?.invoke(it) }
                            sessionUploaded.clear()
                            onSave(vehicle.config.copy(name = name.trim().ifBlank { vehicle.name }, subtitle = subtitle.trim(), imageUrl = nextParked, drivingImageUrl = nextDriving, chargingImageUrl = nextCharging, topDownImageUrl = nextTopDown))
                        }
                        .padding(horizontal = 18.dp, vertical = 9.dp),
                ) { Text("Save", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.onAccent) }
            }
        }
    }
}

@Composable
internal fun VehicleStatePhotoSlot(
    title: String,
    hint: String,
    motionState: VehicleMotionState,
    url: String,
    imageLoader: (suspend (String) -> ByteArray)?,
    uploading: Boolean,
    onUrlChange: (String) -> Unit,
    onPickPhoto: () -> Unit,
    onClear: () -> Unit,
    portrait: Boolean = false,
) {
    val t = LocalWc.current
    val bmp = rememberArtwork(url.takeIf { it.isNotBlank() }, imageLoader, maxDimPx = 1280)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(16.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(if (portrait) 56.dp else 96.dp).height(if (portrait) 80.dp else 56.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color(0xFF101215)).clickable(enabled = !uploading, onClick = onPickPhoto),
                contentAlignment = Alignment.Center,
            ) {
                if (bmp != null) {
                    Image(bmp, contentDescription = title, contentScale = if (portrait) ContentScale.Fit else ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    VehicleFallbackSilhouette(motionState = motionState, drivePhase = 0.25f, pulse = 0.8f, modifier = Modifier.fillMaxSize())
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(hint, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                Spacer(Modifier.height(6.dp))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(t.accent.copy(alpha = if (t.dark) 0.22f else 0.14f))
                            .border(1.dp, t.accent.copy(alpha = 0.55f), RoundedCornerShape(50))
                            .clickable(enabled = !uploading, onClick = onPickPhoto).padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(if (uploading) "Uploading…" else if (url.isBlank()) "Choose photo" else "Change photo", style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
                    }
                    if (url.isNotBlank()) {
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable(onClick = onClear).padding(horizontal = 10.dp, vertical = 4.dp),
                        ) { Text("Remove", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false) }
                    }
                }
            }
        }
        OutlinedTextField(value = url, onValueChange = onUrlChange, placeholder = { Text("Or paste /local/vehicles/car.jpg or https://...", style = WcType.bodySm) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
}

internal fun compressImageUri(ctx: Context, uri: Uri): ByteArray {
    val raw = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Unable to read image")
    val maxDim = 1280
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
    var sample = 1
    while (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2) sample *= 2
    val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: error("Invalid image file")
    val scale = minOf(1f, maxDim.toFloat() / maxOf(decoded.width, decoded.height).coerceAtLeast(1))
    val outBmp = if (scale < 0.99f) {
        decoded.scale((decoded.width * scale).roundToInt(), (decoded.height * scale).roundToInt(), true)
    } else decoded
    val baos = ByteArrayOutputStream()
    outBmp.compress(Bitmap.CompressFormat.JPEG, 88, baos)
    if (outBmp !== decoded) outBmp.recycle()
    decoded.recycle()
    return baos.toByteArray()
}

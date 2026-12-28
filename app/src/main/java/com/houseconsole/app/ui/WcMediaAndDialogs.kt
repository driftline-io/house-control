package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Shared sampled off-thread bitmap decoder + bounded LRU cache so UI composition never blocks on JPEG/PNG I/O. */
object UiBitmapLoader {
    private val fileCache = android.util.LruCache<String, ImageBitmap>(48)

    private fun computeInSampleSize(srcW: Int, srcH: Int, maxDimPx: Int): Int {
        if (maxDimPx <= 0 || srcW <= 0 || srcH <= 0) return 1
        var sample = 1
        var w = srcW
        var h = srcH
        while (w / 2 >= maxDimPx && h / 2 >= maxDimPx) {
            sample *= 2
            w /= 2
            h /= 2
        }
        return sample
    }

    fun decodeFileSampled(path: String, maxDimPx: Int = 512): ImageBitmap? {
        val key = "$path@$maxDimPx"
        fileCache.get(key)?.let { return it }
        val file = File(path)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.path, bounds) }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx)
        }
        val bmp = runCatching { BitmapFactory.decodeFile(file.path, opts)?.asImageBitmap() }.getOrNull() ?: return null
        fileCache.put(key, bmp)
        return bmp
    }

    fun decodeBytesSampled(bytes: ByteArray, maxDimPx: Int = 960): ImageBitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx)
        }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap() }.getOrNull()
    }
}

@Composable
fun rememberDecodedFileBitmap(path: String?, maxDimPx: Int = 480): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(initialValue = null, key1 = path, key2 = maxDimPx) {
        value = if (path.isNullOrBlank()) null else withContext(Dispatchers.IO) { UiBitmapLoader.decodeFileSampled(path, maxDimPx) }
    }
    return bmp
}

@Composable
fun rememberDecodedByteArrayBitmap(bytes: ByteArray?, maxDimPx: Int = 960): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(initialValue = null, key1 = bytes, key2 = maxDimPx) {
        value = if (bytes == null || bytes.isEmpty()) null else withContext(Dispatchers.Default) { UiBitmapLoader.decodeBytesSampled(bytes, maxDimPx) }
    }
    return bmp
}

/** Shared modal dialog scaffold consolidating the recurring card + close button + scroll body shell. */
@Composable
fun WcModalDialog(
    title: String,
    onClose: () -> Unit,
    subtitle: String? = null,
    maxWidth: Dp = 560.dp,
    headerExtra: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = LocalWc.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(onClick = onClose)
                .padding(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = maxWidth)
                    .fillMaxWidth()
                    .heightIn(max = 720.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .border(1.dp, t.border, RoundedCornerShape(24.dp))
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(20.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold), color = t.ink)
                        if (!subtitle.isNullOrBlank()) {
                            Text(subtitle, style = WcType.bodySm, color = t.inkMuted)
                        }
                    }
                    headerExtra?.invoke()
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", tint = t.inkMuted)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content,
                )
                if (footer != null) {
                    Spacer(Modifier.height(12.dp))
                    footer()
                }
            }
        }
    }
}

@Composable
internal fun MiniChip(text: String, bg: Color, fg: Color, border: Color?, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(bg)
            .then(if (border != null) Modifier.border(1.dp, border, RoundedCornerShape(50)) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp),
    ) { Text(text, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = fg, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
}

internal fun formatTimelineClock(epochMs: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
    if (epochMs <= 0L) return "—"
    return com.houseconsole.app.core.HouseUnits.formatClockHm(epochMs, zone, use12Hour = true).lowercase()
}

@Composable
internal fun ChipChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    val t = LocalWc.current
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) t.accent else t.sunken)
            .border(1.dp, if (selected) t.accent else t.border, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) Color.White else t.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun climateModeColor(mode: String): Color = when (mode) {
    "cool" -> Color(0xFF1684C4)
    "heat" -> Color(0xFFDF840C)
    "dry" -> Color(0xFF14B8A6)
    "fan_only" -> Color(0xFF8B5CF6)
    else -> Color(0xFF119B67)
}

@Composable
internal fun BlueprintActionLink(label: String, accent: Color, bg: Color, onClick: () -> Unit) {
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
internal fun SettingPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val t = LocalWc.current
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) t.accent else t.sunken)
            .border(1.dp, if (selected) t.accent else t.border, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) Color.White else t.ink,
        )
    }
}

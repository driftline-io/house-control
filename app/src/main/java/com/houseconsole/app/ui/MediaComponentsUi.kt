package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

private object ArtworkCache {
    private val map = object : LinkedHashMap<String, ImageBitmap>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 16
    }
    @Synchronized fun get(url: String): ImageBitmap? = map[url]
    @Synchronized fun put(url: String, bmp: ImageBitmap) { map[url] = bmp }
    @Synchronized fun clear() { map.clear() }
}

fun clearMediaArtworkCache() { ArtworkCache.clear(); BlurredArtworkCache.clear() }

private object BlurredArtworkCache {
    private val map = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 24
    }
    @Synchronized fun get(url: String): ImageBitmap? = map[url]
    @Synchronized fun put(url: String, bmp: ImageBitmap) { map[url] = bmp }
    @Synchronized fun clear() { map.clear() }
}

/** Loads a one-shot pre-blurred backdrop for an HA entity_picture (zero per-frame GPU blur). */
@Composable
fun rememberBlurredArtwork(url: String?, loader: (suspend (String) -> ByteArray)?): ImageBitmap? {
    var bmp by remember(url) { mutableStateOf(url?.let { BlurredArtworkCache.get(it) }) }
    LaunchedEffect(url, loader) {
        if (url.isNullOrBlank() || loader == null) { bmp = null; return@LaunchedEffect }
        BlurredArtworkCache.get(url)?.let { bmp = it; return@LaunchedEffect }
        val decoded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                val b = loader(url)
                if (b.isEmpty()) null else createBlurredBackdrop(b, targetSize = 80, radius = 4, passes = 3)
            }.getOrNull()
        }
        if (decoded != null) BlurredArtworkCache.put(url, decoded)
        bmp = decoded
    }
    return bmp
}

internal fun computeArtworkSampleSize(outWidth: Int, outHeight: Int, maxDimPx: Int): Int {
    if (outWidth <= 0 || outHeight <= 0 || maxDimPx <= 0) return 1
    var sample = 1
    while (outWidth / sample > maxDimPx || outHeight / sample > maxDimPx) sample *= 2
    return sample
}

/** Loads an HA entity_picture (e.g. album or TV art) lazily, cached in memory to prevent scroll flicker/jumps. */
@Composable
fun rememberArtwork(
    url: String?,
    loader: (suspend (String) -> ByteArray)?,
    maxDimPx: Int = 640,
): ImageBitmap? {
    val cacheKey = url?.takeIf { it.isNotBlank() }?.let { if (maxDimPx == 640) it else "$it@$maxDimPx" }
    var bmp by remember(cacheKey) { mutableStateOf(cacheKey?.let { ArtworkCache.get(it) }) }
    LaunchedEffect(cacheKey, loader) {
        if (url.isNullOrBlank() || cacheKey == null || loader == null) { bmp = null; return@LaunchedEffect }
        ArtworkCache.get(cacheKey)?.let { bmp = it; return@LaunchedEffect }
        val decoded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                val b = loader(url)
                if (b.isEmpty()) return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(b, 0, b.size, bounds)
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = computeArtworkSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx)
                }
                BitmapFactory.decodeByteArray(b, 0, b.size, opts)?.asImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) ArtworkCache.put(cacheKey, decoded)
        bmp = decoded
    }
    return bmp
}

internal fun fmtMediaSecs(secs: Int): String = com.houseconsole.app.core.HouseUnits.formatMmSs(secs)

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

/** Loads an HA entity_picture (e.g. album or TV art) lazily, cached in memory to prevent scroll flicker/jumps. */
@Composable
fun rememberArtwork(url: String?, loader: (suspend (String) -> ByteArray)?): ImageBitmap? {
    var bmp by remember(url) { mutableStateOf(url?.let { ArtworkCache.get(it) }) }
    LaunchedEffect(url, loader) {
        if (url.isNullOrBlank() || loader == null) { bmp = null; return@LaunchedEffect }
        ArtworkCache.get(url)?.let { bmp = it; return@LaunchedEffect }
        val decoded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                val b = loader(url)
                if (b.isEmpty()) return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(b, 0, b.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 640 || bounds.outHeight / sample > 640) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(b, 0, b.size, opts)?.asImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) ArtworkCache.put(url, decoded)
        bmp = decoded
    }
    return bmp
}

internal fun fmtMediaSecs(secs: Int): String = com.houseconsole.app.core.HouseUnits.formatMmSs(secs)

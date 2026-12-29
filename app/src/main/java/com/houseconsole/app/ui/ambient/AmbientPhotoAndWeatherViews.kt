package com.houseconsole.app.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AmbientSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.core.net.toUri

/* -------------------------------------------------------------------------- */
/* PHOTO FRAME SCREENSAVER (IMMICH + LOCAL FOLDER)                            */
/* -------------------------------------------------------------------------- */

@Composable
internal fun AmbientPhotoFrameView(
    settings: AmbientSettings,
    now: ZonedDateTime,
    temp: String?,
    rawCond: String?,
    cond: String?,
    wide: Boolean,
) {
    val ctx = LocalContext.current
    var photoIds by remember(settings.immichUrl, settings.immichAlbumId, settings.localPhotoTreeUri) { mutableStateOf<List<String>>(emptyList()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var currentBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var photoHint by remember { mutableStateOf<String?>(null) }

    val immichOk = settings.immichUrl.isNotBlank() && settings.immichApiKey.isNotBlank()
    val localOk = settings.localPhotoTreeUri.isNotBlank()

    LaunchedEffect(settings.immichUrl, settings.immichApiKey, settings.immichAlbumId, settings.localPhotoTreeUri) {
        photoIds = emptyList()
        currentIndex = 0
        photoHint = null
        if (immichOk) {
            val fetched = fetchImmichAssetIds(settings.immichUrl, settings.immichApiKey, settings.immichAlbumId)
            if (fetched.isNotEmpty()) {
                photoIds = fetched.shuffled()
            } else {
                photoHint = "Couldn't load Immich photos — check URL, API key & album in Settings"
            }
        } else if (localOk) {
            val uris = listLocalTreeImages(ctx, settings.localPhotoTreeUri)
            if (uris.isNotEmpty()) photoIds = uris.shuffled()
            else photoHint = "No photos found in selected folder"
        } else {
            photoHint = "Configure an Immich server or local photo folder in Settings → Ambient"
        }
    }

    LaunchedEffect(photoIds, settings.photoIntervalSec) {
        if (photoIds.isEmpty()) return@LaunchedEffect
        val waitMs = settings.photoIntervalSec.coerceIn(10, 300) * 1000L
        while (true) {
            val id = photoIds[currentIndex % photoIds.size]
            val bmp = if (immichOk) {
                loadImmichThumbnail(settings.immichUrl, settings.immichApiKey, id)
            } else {
                loadLocalImage(ctx, id)
            }
            if (bmp != null) currentBitmap = bmp
            delay(waitMs)
            currentIndex = (currentIndex + 1) % photoIds.size
        }
    }

    // Subtle Ken Burns drift + diagonal pan (respects reduced / still motion)
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val reducedMotion = LocalReducedMotion.current || isStill
    val kbScaleState: State<Float>?
    val kbPanFracState: State<Float>?
    val panSign = if (currentIndex % 2 == 0) 1f else -1f
    if (reducedMotion) {
        kbScaleState = null
        kbPanFracState = null
    } else {
        val inf = rememberInfiniteTransition(label = "ken_burns")
        kbScaleState = inf.animateFloat(
            initialValue = 1.04f,
            targetValue = 1.12f,
            animationSpec = infiniteRepeatable(tween(24_000, easing = LinearEasing), RepeatMode.Reverse),
            label = "kb_scale",
        )
        kbPanFracState = inf.animateFloat(
            initialValue = -1f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(28_000, easing = Motion.EaseBreath), RepeatMode.Reverse),
            label = "kb_pan",
        )
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF06080D))) {
        Crossfade(targetState = currentBitmap, animationSpec = tween(if (isStill) 0 else 1200, easing = Motion.EaseOut), label = "photo_xfade") { bmp ->
            if (bmp != null) {
                Image(
                    bmp,
                    contentDescription = "Photo Frame",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        val s = kbScaleState?.value ?: 1.0f
                        val panFrac = kbPanFracState?.value ?: 0f
                        scaleX = s
                        scaleY = s
                        translationX = (panFrac * panSign * 18f).dp.toPx()
                        translationY = (panFrac * -panSign * 10f).dp.toPx()
                    },
                )
            }
        }
        // Bottom gradient scrim for crisp corner clock readability
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.15f), Color.Transparent, Color.Black.copy(alpha = 0.68f))),
            ),
        )
        if (photoHint != null && currentBitmap == null) {
            Text(
                photoHint!!,
                style = WcType.bodySm,
                color = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
            )
        }
        Column(
            Modifier.align(Alignment.BottomStart).padding(start = 32.dp, bottom = 74.dp),
        ) {
            Text(
                AMBIENT_TIME.format(now),
                style = WcType.headlineXl.copy(fontSize = if (wide) 82.sp else 58.sp, fontWeight = FontWeight.Light, fontFeatureSettings = "tnum"),
                color = Color.White,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(AMBIENT_DATE.format(now), style = WcType.body.copy(fontSize = 16.sp), color = Color.White.copy(alpha = 0.85f))
                if (temp != null) {
                    Text("·", color = Color.White.copy(alpha = 0.5f))
                    WxIcon(rawCond, Color.White, 18.dp)
                    Text(listOfNotNull(temp, cond).joinToString(" "), style = WcType.body.copy(fontSize = 15.sp), color = Color.White.copy(alpha = 0.9f))
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* WEATHER MOOD ANIMATED SCREENSAVER                                          */
/* -------------------------------------------------------------------------- */

@Composable
internal fun AmbientWeatherMoodView(
    now: ZonedDateTime,
    metrics: AmbientHeroMetrics,
    rawCond: String?,
    temp: String?,
    cond: String?,
    sunElev: Double,
    driftX: Dp,
    driftY: Dp,
    wide: Boolean,
    upcomingEvents: List<Event>,
) {
    val wxReduced = LocalReducedMotion.current || LocalMotionLevel.current == MotionLevel.STILL
    val inf = if (!wxReduced) rememberInfiniteTransition(label = "wx_mood") else null
    val animState = inf?.animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart), label = "wx_phase")
    val skyDrift = if (inf != null) inf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(52_000, easing = LinearEasing), RepeatMode.Restart), label = "wx_sky_drift") else remember { mutableFloatStateOf(0f) }

    val isNight = sunElev < -3.0
    val isTwilight = sunElev in -3.0..8.0
    val isRain = rawCond in setOf("rainy", "pouring", "lightning-rainy")
    val isSnow = rawCond in setOf("snowy", "snowy-rainy", "hail")
    val isCloudy = rawCond in setOf("cloudy", "partlycloudy", "fog", "windy")

    val skyColors = when {
        isRain -> listOf(Color(0xFF0E1726), Color(0xFF1E2D45), Color(0xFF0B111C))
        isNight -> listOf(Color(0xFF050A18), Color(0xFF0F1D3A), Color(0xFF070C17))
        isTwilight -> listOf(Color(0xFF1D234A), Color(0xFF8C4256), Color(0xFFE07A47))
        isCloudy -> listOf(Color(0xFF283A52), Color(0xFF475F7A), Color(0xFF1E2B3D))
        else -> listOf(Color(0xFF0C3B7A), Color(0xFF1E6FB8), Color(0xFF3FA0D8))
    }

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val anim = animState?.value ?: 0f
            val d = skyDrift.value.toDouble()
            // Slowly swaying sky gradient angle + gentle atmospheric glow orbs
            val tiltX = (sin(d) * size.width * 0.28).toFloat()
            drawRect(
                brush = Brush.linearGradient(
                    colors = skyColors,
                    start = Offset(size.width * 0.5f - tiltX, 0f),
                    end = Offset(size.width * 0.5f + tiltX, size.height),
                ),
            )
            val atmCenter = Offset(
                size.width * (0.50f + 0.34f * cos(d + 1.2).toFloat()),
                size.height * (0.42f + 0.26f * sin(d).toFloat()),
            )
            val atmCol = when {
                isTwilight -> Color(0xFFF2AE30)
                isNight -> Color(0xFF588DFF)
                isRain -> Color(0xFF4DB6F2)
                else -> Color(0xFF7DD3FC)
            }
            val atmR = size.maxDimension * 0.56f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(atmCol.copy(alpha = if (isNight) 0.14f else 0.20f), Color.Transparent),
                    atmCenter,
                    atmR,
                ),
                radius = atmR,
                center = atmCenter,
            )
            // Sun glow / Moon glow (gently breathing & swaying)
            if (!isRain && !isNight) {
                val sunCenter = Offset(
                    size.width * (0.76f + 0.08f * cos(d).toFloat()),
                    size.height * ((if (isTwilight) 0.56f else 0.22f) + 0.05f * sin(d).toFloat()),
                )
                val glow = if (isTwilight) Color(0xFFFFB74D) else Color(0xFFFFF3C4)
                val sunR = size.minDimension * (0.42f + 0.04f * sin(d).toFloat())
                drawCircle(
                    brush = Brush.radialGradient(listOf(glow.copy(alpha = 0.55f), glow.copy(alpha = 0.14f), Color.Transparent), sunCenter, sunR),
                    radius = sunR,
                    center = sunCenter,
                )
            }
            if (isNight && !isRain) {
                for (i in 0 until 45) {
                    val sx = ((i * 73 + 19) % 100) / 100f * size.width
                    val sy = ((i * 41 + 11) % 68) / 100f * size.height
                    val twinkle = 0.35f + 0.55f * absSin((anim * 2f + i * 0.17f) * PI)
                    drawCircle(Color.White.copy(alpha = twinkle), radius = if (i % 5 == 0) 2.2f else 1.3f, center = Offset(sx, sy))
                }
            }
            if (isCloudy || isRain) {
                for (i in 0 until 5) {
                    val cx = (((i * 0.24f) + anim * (0.14f + i * 0.03f)) % 1.3f - 0.15f) * size.width
                    val cy = (0.14f + (i % 3) * 0.13f) * size.height
                    val r = size.minDimension * (0.16f + (i % 2) * 0.06f)
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color.White.copy(alpha = if (isRain) 0.10f else 0.18f), Color.Transparent), Offset(cx, cy), r),
                        radius = r,
                        center = Offset(cx, cy),
                    )
                }
            }
            if (isRain) {
                val drop = Color(0xFF93C5FD).copy(alpha = 0.42f)
                for (i in 0 until 48) {
                    val x = ((i * 31 + 7) % 100) / 100f * size.width
                    val y = (((i * 19) % 100) / 100f + anim * (3.0f + (i % 3) * 0.6f)) % 1f * size.height
                    drawLine(drop, Offset(x, y), Offset(x - 6f, y + 28f), strokeWidth = 1.8f, cap = StrokeCap.Round)
                }
            }
            if (isSnow) {
                for (i in 0 until 36) {
                    val baseX = ((i * 43 + 5) % 100) / 100f * size.width
                    val sway = sin((anim * 2f * PI + i).toDouble()).toFloat() * 14f
                    val y = (((i * 29) % 100) / 100f + anim * (1.2f + (i % 3) * 0.2f)) % 1f * size.height
                    drawCircle(Color.White.copy(alpha = 0.62f), radius = 2.5f + (i % 3), center = Offset(baseX + sway, y))
                }
            }
        }

        val weatherEyebrow = when {
            isRain -> "RAINY SKY"
            isSnow -> "SNOWFALL"
            isNight -> "CLEAR NIGHT"
            isTwilight -> "TWILIGHT"
            isCloudy -> "OVERCAST SKY"
            else -> "LIVE WEATHER"
        }
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = metrics.topPaddingDp.dp, bottom = metrics.bottomReserveDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AmbientHeroHeader(
                now = now,
                metrics = metrics,
                primaryInk = Color.White,
                mutedInk = Color.White.copy(alpha = 0.84f),
                pillBg = Color.Black.copy(alpha = 0.28f),
                pillBorder = Color.White.copy(alpha = 0.18f),
                driftX = driftX,
                driftY = driftY,
                eyebrow = weatherEyebrow,
                eyebrowColor = Color.White.copy(alpha = 0.72f),
                temp = temp,
                rawCond = rawCond,
                cond = cond ?: "Weather",
                weatherIconTint = Color.White,
                showWeatherPill = true,
                wide = wide,
            )
            if (upcomingEvents.isNotEmpty()) {
                Spacer(Modifier.height(22.dp))
                Column(
                    modifier = Modifier
                        .graphicsLayer {
                            translationX = driftX.toPx()
                            translationY = driftY.toPx()
                        }
                        .padding(horizontal = if (wide) 36.dp else 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    upcomingEvents.forEach { ev ->
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.26f))
                                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(ev.cal.color))
                            Spacer(Modifier.width(9.dp))
                            Text(
                                "${ev.summary} · ${if (ev.allDay) "All day" else AMBIENT_EVT_TIME.format(ev.start).lowercase()}",
                                style = WcType.bodySm.copy(fontSize = 13.5.sp),
                                color = Color.White.copy(alpha = 0.86f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun absSin(rad: Double): Float = kotlin.math.abs(sin(rad)).toFloat()

/* -------------------------------------------------------------------------- */
/* IMMICH & LOCAL PHOTO HELPERS                                               */
/* -------------------------------------------------------------------------- */

private val photoHttp by lazy {
    OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor { chain ->
            val req = chain.request()
            if (req.url.scheme.equals("http", ignoreCase = true) && !com.houseconsole.app.core.Endpoints.isLocalAddress(req.url.toString())) {
                throw java.io.IOException("Blocked cleartext HTTP request to non-local Immich host")
            }
            chain.proceed(req)
        }
        .build()
}
private val photoJson = Json { ignoreUnknownKeys = true }

private suspend fun fetchImmichAssetIds(baseUrl: String, apiKey: String, albumId: String): List<String> = withContext(Dispatchers.IO) {
    val parsedBase = baseUrl.trim().trimEnd('/').toHttpUrlOrNull() ?: return@withContext emptyList()
    runCatching {
        val req = if (albumId.isNotBlank()) {
            val url = parsedBase.newBuilder()
                .addPathSegment("api")
                .addPathSegment("albums")
                .addPathSegment(albumId.trim())
                .build()
            Request.Builder()
                .url(url)
                .header("x-api-key", apiKey.trim())
                .build()
        } else {
            val url = parsedBase.newBuilder()
                .addPathSegment("api")
                .addPathSegment("search")
                .addPathSegment("metadata")
                .build()
            val body = """{"type":"IMAGE","size":80}""".toRequestBody("application/json".toMediaType())
            Request.Builder()
                .url(url)
                .header("x-api-key", apiKey.trim())
                .post(body)
                .build()
        }
        photoHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            val root = photoJson.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val arr = if (albumId.isNotBlank()) {
                root["assets"]?.jsonArray
            } else {
                root["assets"]?.jsonObject?.get("items")?.jsonArray
            }.orEmpty()
            arr.mapNotNull { (it.jsonObject["id"] as? JsonPrimitive)?.content }
        }
    }.getOrDefault(emptyList())
}

private suspend fun loadImmichThumbnail(baseUrl: String, apiKey: String, assetId: String): ImageBitmap? = withContext(Dispatchers.IO) {
    val parsedBase = baseUrl.trim().trimEnd('/').toHttpUrlOrNull() ?: return@withContext null
    runCatching {
        val url = parsedBase.newBuilder()
            .addPathSegment("api")
            .addPathSegment("assets")
            .addPathSegment(assetId.trim())
            .addPathSegment("thumbnail")
            .addQueryParameter("size", "preview")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("x-api-key", apiKey.trim())
            .build()
        photoHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val bytes = resp.body?.bytes() ?: return@withContext null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
    }.getOrNull()
}

private suspend fun listLocalTreeImages(ctx: Context, treeUriStr: String): List<String> = withContext(Dispatchers.IO) {
    runCatching {
        val treeUri = treeUriStr.toUri()
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val out = mutableListOf<String>()
        ctx.contentResolver.query(
            childrenUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null,
        )?.use { cursor ->
            while (cursor.moveToNext() && out.size < 120) {
                val id = cursor.getString(0) ?: continue
                val mime = cursor.getString(1) ?: ""
                if (mime.startsWith("image/")) {
                    out += DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString()
                }
            }
        }
        out
    }.getOrDefault(emptyList())
}

private suspend fun loadLocalImage(ctx: Context, uriStr: String): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        ctx.contentResolver.openInputStream(uriStr.toUri())?.use { stream ->
            val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
            BitmapFactory.decodeStream(stream, null, opts)?.asImageBitmap()
        }
    }.getOrNull()
}

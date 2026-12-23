package com.houseconsole.app.ui

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.util.Log
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.houseconsole.app.family.DetectedTrip
import com.houseconsole.app.family.DrivingEventKind
import com.houseconsole.app.family.FamilyLocatorCore
import com.houseconsole.app.family.FamilyMemberStatus
import com.houseconsole.app.family.GpsPoint
import com.houseconsole.app.family.MotionState
import com.houseconsole.app.family.ResolvedPlace
import com.houseconsole.app.family.TrackedTagStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class FamilyMapController {
    internal var webView: WebView? = null

    fun fitAll() {
        webView?.post { webView?.evaluateJavascript("window.FamilyMap && window.FamilyMap.fitAll();", null) }
    }

    fun focus(lat: Double, lon: Double, zoom: Double = 15.5) {
        webView?.post { webView?.evaluateJavascript("window.FamilyMap && window.FamilyMap.focus($lon, $lat, $zoom);", null) }
    }

    fun zoomIn() {
        webView?.post { webView?.evaluateJavascript("window.FamilyMap && window.FamilyMap.zoomIn();", null) }
    }

    fun zoomOut() {
        webView?.post { webView?.evaluateJavascript("window.FamilyMap && window.FamilyMap.zoomOut();", null) }
    }

    fun resetNorth() {
        webView?.post { webView?.evaluateJavascript("window.FamilyMap && window.FamilyMap.resetNorth();", null) }
    }
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun FamilyMapView(
    controller: FamilyMapController,
    dark: Boolean,
    mapMode: String,
    members: List<FamilyMemberStatus>,
    places: List<ResolvedPlace>,
    tags: List<TrackedTagStatus>,
    selectedPersonId: String?,
    followSelected: Boolean,
    selectedTrip: DetectedTrip?,
    snappedTripCoords: List<Pair<Double, Double>>,
    retracePoints: List<GpsPoint>,
    showRetrace: Boolean,
    imperial: Boolean,
    avatarDataUrls: Map<String, String>,
    onSelectPerson: (String) -> Unit,
    onSelectTag: (String) -> Unit,
    modifier: Modifier = Modifier,
    externalTilesEnabled: Boolean = true,
) {
    val context = LocalContext.current
    val homeZone = LocalHomeZone.current
    val timeFmt = remember(homeZone) { DateTimeFormatter.ofPattern("h:mm a").withZone(homeZone) }

    val payloadJson = remember(
        dark,
        mapMode,
        members,
        places,
        tags,
        selectedPersonId,
        followSelected,
        selectedTrip,
        snappedTripCoords,
        retracePoints,
        showRetrace,
        imperial,
        avatarDataUrls,
    ) {
        val nowSec = System.currentTimeMillis() / 1000.0
        val followed = if (followSelected && selectedPersonId != null) {
            members.firstOrNull { it.personId == selectedPersonId && it.lat != null && it.lon != null }
        } else null

        buildJsonObject {
            put("dark", dark)
            put("mode", mapMode)
            put("fitTrip", selectedTrip != null)
            if (followed != null) {
                put("followCoord", buildJsonArray { add(JsonPrimitive(followed.lon!!)); add(JsonPrimitive(followed.lat!!)) })
            }
            put(
                "places",
                buildJsonArray {
                    places.forEach { z ->
                        add(
                            buildJsonObject {
                                put("name", z.name)
                                put("lat", z.lat)
                                put("lon", z.lon)
                                put("radius", z.radiusMeters)
                            },
                        )
                    }
                },
            )
            put(
                "people",
                buildJsonArray {
                    members.forEach { m ->
                        val lat = m.lat ?: return@forEach
                        val lon = m.lon ?: return@forEach
                        val statusPill = when (m.motionState) {
                            MotionState.DRIVING -> "Driving · ${FamilyLocatorCore.formatSpeed(m.speedKmh ?: 0.0, imperial)}"
                            MotionState.WALKING -> "Walking"
                            MotionState.PHONE_DEAD -> "Phone dead"
                            MotionState.NO_SIGNAL -> "No signal"
                            else -> {
                                val ago = FamilyLocatorCore.formatRelativeAgo(m.lastUpdatedSec, nowSec)
                                listOfNotNull(m.placeName, ago.takeIf { it.isNotBlank() && it != "just now" }).joinToString(" · ")
                            }
                        }
                        add(
                            buildJsonObject {
                                put("id", m.personId)
                                put("name", m.name.substringBefore(' '))
                                put("initials", m.initials)
                                put("color", m.accentHex)
                                put("lat", lat)
                                put("lon", lon)
                                put("status", statusPill)
                                put("driving", m.motionState == MotionState.DRIVING)
                                put("alert", m.motionState == MotionState.PHONE_DEAD || m.motionState == MotionState.NO_SIGNAL)
                                put("selected", m.personId == selectedPersonId)
                                m.batteryPct?.let { put("battery", it) }
                                avatarDataUrls[m.personId]?.let { put("avatarDataUrl", it) }
                            },
                        )
                    }
                },
            )
            put(
                "tags",
                buildJsonArray {
                    tags.forEach { tg ->
                        val lat = tg.lat ?: return@forEach
                        val lon = tg.lon ?: return@forEach
                        add(
                            buildJsonObject {
                                put("id", tg.id)
                                put("name", tg.name)
                                put("lat", lat)
                                put("lon", lon)
                                put("isVehicle", tg.isVehicle)
                            },
                        )
                    }
                },
            )
            if (selectedTrip != null) {
                val coords = if (snappedTripCoords.size >= 2) snappedTripCoords else selectedTrip.points.map { it.lat to it.lon }
                put(
                    "trip",
                    buildJsonObject {
                        put(
                            "color",
                            when {
                                selectedTrip.isLive -> "#119B67"
                                selectedTrip.isDrive -> "#1684C4"
                                else -> "#9387F7"
                            },
                        )
                        put(
                            "coords",
                            buildJsonArray {
                                coords.forEach { (la, lo) ->
                                    add(buildJsonArray { add(JsonPrimitive(lo)); add(JsonPrimitive(la)) })
                                }
                            },
                        )
                        put(
                            "gaps",
                            buildJsonArray {
                                selectedTrip.gapSegments.forEach { (a, b) ->
                                    add(
                                        buildJsonArray {
                                            add(buildJsonArray { add(JsonPrimitive(a.lon)); add(JsonPrimitive(a.lat)) })
                                            add(buildJsonArray { add(JsonPrimitive(b.lon)); add(JsonPrimitive(b.lat)) })
                                        },
                                    )
                                }
                            },
                        )
                        put(
                            "events",
                            buildJsonArray {
                                selectedTrip.events.forEach { ev ->
                                    val kindKey = when (ev.kind) {
                                        DrivingEventKind.SPEEDING -> "speeding"
                                        DrivingEventKind.HARD_BRAKE -> "hard_brake"
                                        DrivingEventKind.RAPID_ACCEL -> "rapid_accel"
                                    }
                                    val detail = when (ev.kind) {
                                        DrivingEventKind.SPEEDING -> "${FamilyLocatorCore.formatSpeed(ev.peakSpeedKmh, imperial)} · ${timeFmt.format(Instant.ofEpochSecond(ev.epochSec.toLong()))}"
                                        else -> "${"%.2f".format(java.util.Locale.US, ev.gForce)}g · ${timeFmt.format(Instant.ofEpochSecond(ev.epochSec.toLong()))}"
                                    }
                                    add(
                                        buildJsonObject {
                                            put("kind", kindKey)
                                            put("title", ev.kind.label)
                                            put("detail", detail)
                                            put("lat", ev.lat)
                                            put("lon", ev.lon)
                                        },
                                    )
                                }
                            },
                        )
                    },
                )
            }
            if (showRetrace && retracePoints.size >= 2) {
                put(
                    "retrace",
                    buildJsonArray {
                        // Partition movement into driving (#1684C4) vs walking (#9387F7) polylines
                        var curDriving = (retracePoints.first().speedKmh ?: 0.0) >= FamilyLocatorCore.DRIVING_LIVE_KMH
                        val chunk = mutableListOf(retracePoints.first())
                        fun flushChunk() {
                            if (chunk.size >= 2) {
                                add(
                                    buildJsonObject {
                                        put("color", if (curDriving) "#1684C4" else "#9387F7")
                                        put(
                                            "coords",
                                            buildJsonArray {
                                                chunk.forEach { pt ->
                                                    add(buildJsonArray { add(JsonPrimitive(pt.lon)); add(JsonPrimitive(pt.lat)) })
                                                }
                                            },
                                        )
                                    },
                                )
                            }
                        }
                        for (i in 1 until retracePoints.size) {
                            val pt = retracePoints[i]
                            val drv = (pt.speedKmh ?: 0.0) >= FamilyLocatorCore.DRIVING_LIVE_KMH
                            val gap = pt.epochSec - retracePoints[i - 1].epochSec > FamilyLocatorCore.GAP_MIN_SEC
                            if (drv != curDriving || gap) {
                                if (!gap) chunk += pt
                                flushChunk()
                                chunk.clear()
                                chunk += pt
                                curDriving = drv
                            } else {
                                chunk += pt
                            }
                        }
                        flushChunk()
                    },
                )
            }
        }.toString()
    }

    val latestPayload = rememberUpdatedState(payloadJson)
    val latestOnSelectPerson = rememberUpdatedState(onSelectPerson)
    val latestOnSelectTag = rememberUpdatedState(onSelectTag)
    var pageReady by remember { mutableStateOf(false) }

    val webView = remember(context, externalTilesEnabled) {
        val initialDarkParam = if (dark) "1" else "0"
        val offlineParam = if (externalTilesEnabled) "0" else "1"
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(if (dark) 0xFF0B1220.toInt() else 0xFFEAF0F6.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.setSupportZoom(false)
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN,
                    MotionEvent.ACTION_POINTER_DOWN,
                    MotionEvent.ACTION_MOVE,
                    -> v.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL,
                    -> v.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                    if (com.houseconsole.app.BuildConfig.DEBUG && cm != null) {
                        Log.d("FamilyMapJS", "${cm.messageLevel()}: ${cm.message()} (${cm.sourceId()}:${cm.lineNumber()})")
                    }
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                private val allowedAssets = setOf("family_map.html", "maplibre-gl.js", "maplibre-gl.css")

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    val isSelf = uri.scheme == "https" && uri.host == "familymap.local" && uri.path == "/family_map.html"
                    return !isSelf
                }

                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val url = request?.url ?: return null
                    if (url.scheme != "https" || url.host != "familymap.local") {
                        return if (!externalTilesEnabled) {
                            WebResourceResponse("text/plain", "UTF-8", 403, "Offline", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                        } else null
                    }
                    val assetName = url.path?.trimStart('/')?.takeIf { it in allowedAssets }
                        ?: return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                    val mime = when {
                        assetName.endsWith(".html") -> "text/html"
                        assetName.endsWith(".js") -> "application/javascript"
                        assetName.endsWith(".css") -> "text/css"
                        else -> "application/octet-stream"
                    }
                    return runCatching {
                        val stream = context.assets.open("maplibre/$assetName")
                        WebResourceResponse(mime, "UTF-8", 200, "OK", emptyMap(), stream)
                    }.getOrNull()
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    pageReady = true
                    val escaped = JsonPrimitive(latestPayload.value).toString()
                    view?.evaluateJavascript("window.FamilyMap && window.FamilyMap.setState($escaped);", null)
                }
            }
            addJavascriptInterface(
                object {
                    @JavascriptInterface
                    fun onMapReady() {
                        post {
                            pageReady = true
                            val escaped = JsonPrimitive(latestPayload.value).toString()
                            evaluateJavascript("window.FamilyMap && window.FamilyMap.setState($escaped);", null)
                        }
                    }

                    @JavascriptInterface
                    fun onSelectPerson(id: String) {
                        post { latestOnSelectPerson.value(id) }
                    }

                    @JavascriptInterface
                    fun onSelectTag(id: String) {
                        post { latestOnSelectTag.value(id) }
                    }
                },
                "AndroidBridge",
            )
            loadUrl("https://familymap.local/family_map.html?dark=$initialDarkParam&offline=$offlineParam")
        }
    }

    DisposableEffect(webView, controller) {
        controller.webView = webView
        onDispose {
            if (controller.webView === webView) controller.webView = null
            webView.destroy()
        }
    }

    LaunchedEffect(payloadJson, pageReady) {
        if (!pageReady) return@LaunchedEffect
        val escaped = JsonPrimitive(payloadJson).toString()
        webView.evaluateJavascript("window.FamilyMap && window.FamilyMap.setState($escaped);", null)
    }

    AndroidView(
        factory = { webView },
        modifier = modifier.excludeGlobalMultiTouch(),
    )
}

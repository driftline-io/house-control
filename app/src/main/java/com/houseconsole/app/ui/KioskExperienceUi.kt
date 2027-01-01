package com.houseconsole.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.houseconsole.app.core.AmbientSettings
import com.houseconsole.app.core.CurveInterpolator
import com.houseconsole.app.core.CurvePoint
import com.houseconsole.app.core.GestureSettings
import com.houseconsole.app.core.KioskCurveConfig
import com.houseconsole.app.core.PresenceSettings
import com.houseconsole.app.kiosk.KioskLockManager
import com.houseconsole.app.kiosk.KioskPreferences
import com.houseconsole.app.kiosk.MotionWakeService
import com.houseconsole.app.kiosk.TabletSensorPublisher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/* -------------------------------------------------------------------------- */
/* MULTI-TOUCH QUICK GESTURE MODIFIER (2-FINGER SWIPE & 3-FINGER TAP)         */
/* -------------------------------------------------------------------------- */

/**
 * Tracks root-space bounds of interactive multi-touch surfaces (such as the Family map
 * or interactive canvas) where global 2-finger swipe / 3-finger tap gestures must be suppressed
 * so pinch-zoom, rotate, tilt, and two-finger pan work unobstructed.
 */
class MultiTouchExclusionRegistry {
    private val zones = LinkedHashMap<Any, Rect>()

    fun update(key: Any, boundsInRoot: Rect) {
        if (boundsInRoot.width > 0f && boundsInRoot.height > 0f) {
            zones[key] = boundsInRoot
        } else {
            zones.remove(key)
        }
    }

    fun remove(key: Any) {
        zones.remove(key)
    }

    fun contains(pointInRoot: Offset): Boolean =
        zones.values.any { it.contains(pointInRoot) }

    fun containsAny(pointsInRoot: Iterable<Offset>): Boolean =
        pointsInRoot.any { pt -> zones.values.any { it.contains(pt) } }
}

val LocalMultiTouchExclusionRegistry = staticCompositionLocalOf<MultiTouchExclusionRegistry?> { null }

/**
 * Registers this composable's root bounds in [LocalMultiTouchExclusionRegistry] so any
 * multi-touch gesture touching this area will not trigger global app gestures.
 */
@Composable
fun Modifier.excludeGlobalMultiTouch(): Modifier {
    val registry = LocalMultiTouchExclusionRegistry.current ?: return this
    val key = remember { Any() }
    DisposableEffect(registry, key) {
        onDispose { registry.remove(key) }
    }
    return this.onGloballyPositioned { coords ->
        if (coords.isAttached) {
            registry.update(key, coords.boundsInRoot())
        } else {
            registry.remove(key)
        }
    }
}

internal enum class TwoFingerSwipeDirection { NONE, UP, DOWN }

/**
 * Pure classifier for a deliberate two-finger parallel vertical swipe.
 * Rejects pinch/spread gestures, one-finger-anchored zooms, horizontal/diagonal pans,
 * and counter-directional finger movements.
 */
internal fun classifyTwoFingerVerticalSwipe(
    start0: Offset,
    start1: Offset,
    cur0: Offset,
    cur1: Offset,
    thresholdPx: Float = 135f,
): TwoFingerSwipeDirection {
    val dy0 = cur0.y - start0.y
    val dy1 = cur1.y - start1.y
    // Both fingers must move in the same vertical direction
    if (dy0 * dy1 <= 0f) return TwoFingerSwipeDirection.NONE
    // Each finger individually must travel meaningfully (rejects 1-finger-anchored pinch/rotate)
    val minEachY = thresholdPx * 0.6f
    if (abs(dy0) < minEachY || abs(dy1) < minEachY) return TwoFingerSwipeDirection.NONE

    val avgDy = (dy0 + dy1) / 2f
    if (abs(avgDy) < thresholdPx) return TwoFingerSwipeDirection.NONE

    // Cumulative horizontal centroid drift must be clearly smaller than vertical travel
    val avgDx = ((cur0.x - start0.x) + (cur1.x - start1.x)) / 2f
    if (abs(avgDy) <= abs(avgDx) * 1.6f) return TwoFingerSwipeDirection.NONE

    // Reject pinch-in / spread-out gestures where inter-finger distance changes substantially
    val startDist = hypot(start1.x - start0.x, start1.y - start0.y)
    val curDist = hypot(cur1.x - cur0.x, cur1.y - cur0.y)
    val spanChange = abs(curDist - startDist)
    if (spanChange > abs(avgDy) * 0.45f) return TwoFingerSwipeDirection.NONE

    return if (avgDy > 0f) TwoFingerSwipeDirection.DOWN else TwoFingerSwipeDirection.UP
}

/**
 * Lightweight multi-finger gesture detector attached to the root container.
 * Leaves normal 1-finger scrolling & tapping untouched and steps aside completely over
 * surfaces marked with [Modifier.excludeGlobalMultiTouch]; detects:
 *  - 2-finger parallel vertical swipe down / up (threshold >= 72dp)
 *  - 3-finger quick tap
 */
object MultiTouchHelper {
    @Composable
    fun Modifier.attach(
        enabled: Boolean,
        exclusionRegistry: MultiTouchExclusionRegistry? = LocalMultiTouchExclusionRegistry.current,
        onTwoFingerSwipeDown: () -> Unit,
        onTwoFingerSwipeUp: () -> Unit,
        onThreeFingerTap: () -> Unit,
    ): Modifier {
        val latestDown = rememberUpdatedState(onTwoFingerSwipeDown)
        val latestUp = rememberUpdatedState(onTwoFingerSwipeUp)
        val latestTap = rememberUpdatedState(onThreeFingerTap)
        var originInRoot by remember { mutableStateOf(Offset.Zero) }
        return this
            .onGloballyPositioned { coords ->
                if (coords.isAttached) originInRoot = coords.positionInRoot()
            }
            .houseMultiTouchGestures(
                enabled = enabled,
                onTwoFingerSwipeDown = { latestDown.value() },
                onTwoFingerSwipeUp = { latestUp.value() },
                onThreeFingerTap = { latestTap.value() },
                exclusionRegistry = exclusionRegistry,
                containerOriginInRoot = { originInRoot },
            )
    }
}

fun Modifier.houseMultiTouchGestures(
    enabled: Boolean,
    onTwoFingerSwipeDown: () -> Unit,
    onTwoFingerSwipeUp: () -> Unit,
    onThreeFingerTap: () -> Unit,
    exclusionRegistry: MultiTouchExclusionRegistry? = null,
    containerOriginInRoot: () -> Offset = { Offset.Zero },
): Modifier = if (!enabled) this else pointerInput(enabled, exclusionRegistry) {
    val swipeThresholdPx = 72.dp.toPx().coerceAtLeast(130f)
    awaitEachGesture {
        val firstDown = awaitFirstDown(requireUnconsumed = false)
        var suppressed = exclusionRegistry?.contains(firstDown.position + containerOriginInRoot()) == true
        var maxPointers = 1
        var trackedIds: Pair<PointerId, PointerId>? = null
        var start0 = Offset.Zero
        var start1 = Offset.Zero
        var fired = false
        val startTime = System.currentTimeMillis()
        while (true) {
            val event = awaitPointerEvent()
            val pressed = event.changes.filter { it.pressed }
            if (pressed.size > maxPointers) maxPointers = pressed.size
            if (!suppressed && exclusionRegistry != null && pressed.isNotEmpty()) {
                val origin = containerOriginInRoot()
                if (exclusionRegistry.containsAny(pressed.map { it.position + origin })) {
                    suppressed = true
                }
            }
            if (pressed.isEmpty()) {
                val dur = System.currentTimeMillis() - startTime
                if (!suppressed && !fired && maxPointers >= 3 && dur < 420L) {
                    onThreeFingerTap()
                }
                break
            }
            if (!suppressed && !fired) {
                if (pressed.size == 2) {
                    val p0 = pressed[0]
                    val p1 = pressed[1]
                    val ids = trackedIds
                    if (ids == null) {
                        trackedIds = p0.id to p1.id
                        start0 = p0.position
                        start1 = p1.position
                    } else {
                        val cur0 = pressed.firstOrNull { it.id == ids.first }?.position
                        val cur1 = pressed.firstOrNull { it.id == ids.second }?.position
                        if (cur0 == null || cur1 == null) {
                            trackedIds = p0.id to p1.id
                            start0 = p0.position
                            start1 = p1.position
                        } else {
                            when (classifyTwoFingerVerticalSwipe(start0, start1, cur0, cur1, swipeThresholdPx)) {
                                TwoFingerSwipeDirection.DOWN -> {
                                    fired = true
                                    onTwoFingerSwipeDown()
                                }
                                TwoFingerSwipeDirection.UP -> {
                                    fired = true
                                    onTwoFingerSwipeUp()
                                }
                                TwoFingerSwipeDirection.NONE -> Unit
                            }
                        }
                    }
                } else {
                    trackedIds = null
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* LIGHTWEIGHT DOUBLE-CLAP DETECTOR (PURE TRANSIENT STATE MACHINE)            */
/* -------------------------------------------------------------------------- */

/** Pure double-clap transient state machine (unit-testable). */
class ClapStateMachine(
    private val minGapMs: Long = 160L,
    private val maxGapMs: Long = 700L,
    private val cooldownMs: Long = 1800L,
) {
    private var noiseFloor = 900.0
    private var lastClapMs = 0L
    private var lastTriggerMs = 0L
    private var inSpike = false

    /** Feeds one 20–40ms audio frame's peak & RMS amplitude. Returns `true` when a double-clap completes. */
    fun feed(rms: Double, peak: Double, nowMs: Long): Boolean {
        val threshold = maxOf(noiseFloor * 4.2, 4200.0)
        val isSharpClap = peak > threshold && rms > noiseFloor * 2.4 && (peak / rms.coerceAtLeast(1.0)) > 1.8
        if (isSharpClap && !inSpike) {
            inSpike = true
            val gap = nowMs - lastClapMs
            if (lastClapMs > 0L && gap in minGapMs..maxGapMs && (lastTriggerMs == 0L || (nowMs - lastTriggerMs) >= cooldownMs)) {
                lastTriggerMs = nowMs
                lastClapMs = 0L
                return true
            }
            lastClapMs = nowMs
        } else if (!isSharpClap) {
            inSpike = false
            // Freeze baseline adaptation during silence so quiet rooms never drift noiseFloor down toward 0.
            if (rms > 120.0) {
                noiseFloor = (noiseFloor * 0.95 + rms * 0.05).coerceIn(250.0, 5000.0)
            }
        }
        return false
    }
}

/** Optional opt-in background double-clap listener using Android's AudioRecord. */
class ClapListener(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onDoubleClap: () -> Unit,
) {
    private var job: Job? = null

    @SuppressLint("MissingPermission")
    fun setEnabled(enable: Boolean) {
        if (!enable) {
            job?.cancel()
            job = null
            return
        }
        if (job != null) return
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) return

        job = scope.launch(Dispatchers.IO) {
            val rate = 16000
            val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(1024)
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf)
            }.getOrNull() ?: return@launch
            val sm = ClapStateMachine()
            val buf = ShortArray(512) // ~32ms frames
            try {
                rec.startRecording()
                while (isActive) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    var sumSq = 0.0
                    var peak = 0.0
                    for (i in 0 until n) {
                        val v = abs(buf[i].toDouble())
                        if (v > peak) peak = v
                        sumSq += v * v
                    }
                    val rms = sqrt(sumSq / n)
                    if (sm.feed(rms, peak, System.currentTimeMillis())) {
                        onDoubleClap()
                    }
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { rec.stop() }
                runCatching { rec.release() }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* AMBIENT & ANDROID SCREEN SAVER SETTINGS CARD (ALL EDITIONS)                */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AmbientSettingsCard(
    prefs: KioskPreferences,
    onPreviewAmbient: () -> Unit = {},
    onAmbientEnabledChange: ((Boolean) -> Unit)? = null,
    showInAppIdleControls: Boolean = true,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val ambient by prefs.ambient.collectAsStateWithLifecycle()

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            prefs.setAmbient(
                ambient.copy(
                    enabled = true,
                    enabledModes = ambient.enabledModes + "photos",
                    localPhotoTreeUri = uri.toString(),
                    mode = "photos",
                ),
            )
        }
    }

    val effectiveMode = ambient.effectiveMode()
    val canPreview = ambient.enabledModes.isNotEmpty() || ambient.autoNowPlaying
    WcCard(padding = 20.dp) {
        Text("AMBIENT & SCREEN SAVER", style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
        Spacer(Modifier.height(4.dp))
        Text(
            if (showInAppIdleControls) {
                "Customize display modes for Ambient Mode & Android Screen Saver"
            } else {
                "Customize display modes for your charging Screen Saver & Ambient preview"
            },
            style = WcType.bodySm,
            color = t.ink,
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.sunken)
                    .border(1.dp, t.border, RoundedCornerShape(50))
                    .clickable { com.houseconsole.app.ambient.HouseAmbientDreamService.openSystemScreenSaverSettings(ctx) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text("Android Screen Saver", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
            }
            if (canPreview) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(t.accent).clickable(onClick = onPreviewAmbient)
                        .padding(horizontal = 13.dp, vertical = 6.dp),
                ) {
                    Text("Preview", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(
            "DISPLAY MODES",
            style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp),
            color = t.inkMuted,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Toggle which screensavers appear, or tap an enabled one to configure it",
            style = WcType.bodySm.copy(fontSize = 11.5.sp),
            color = t.inkMuted,
        )
        Spacer(Modifier.height(8.dp))
        val modeDefs = listOf(
            Triple("clock", "Classic Clock", "Digital, Analog or Minimal face"),
            Triple("photos", "Photo Frame", "Immich album or local photo folder"),
            Triple("weather", "Weather Mood", "Animated atmospheric sky & forecast"),
            Triple("night_sky", "Night Sky", "Live starfield, constellations & moon"),
            Triple("energy", "Energy Flow", "Live solar, battery, grid & home load"),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            modeDefs.forEach { (id, lbl, desc) ->
                val isEnabled = id in ambient.enabledModes
                val isActive = isEnabled && effectiveMode == id
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isActive) t.accent.copy(alpha = 0.08f) else t.sunken)
                        .border(
                            1.dp,
                            if (isActive) t.accent.copy(alpha = 0.45f) else t.border,
                            RoundedCornerShape(14.dp),
                        )
                        .clickable(enabled = isEnabled) {
                            prefs.setAmbient(ambient.copy(mode = id))
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    lbl,
                                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isEnabled) t.ink else t.inkMuted,
                                )
                                if (isActive) {
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50)).background(t.accent)
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    ) {
                                        Text("Active", style = WcType.label.copy(fontSize = 9.5.sp), color = Color.White)
                                    }
                                }
                            }
                            Text(desc, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = isEnabled,
                            onCheckedChange = { on ->
                                val nextModes = if (on) ambient.enabledModes + id else ambient.enabledModes - id
                                val nextMode = when {
                                    on && ambient.enabledModes.isEmpty() -> id
                                    !on && ambient.mode == id -> AmbientSettings.ALL_MODES.firstOrNull { it in nextModes } ?: ambient.mode
                                    else -> ambient.mode
                                }
                                prefs.setAmbient(ambient.copy(enabledModes = nextModes, mode = nextMode))
                            },
                        )
                    }
                    if (isEnabled && id == "clock") {
                        Spacer(Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Clock face:", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                            listOf("digital" to "Digital", "analog" to "Analog", "minimal" to "Minimal").forEach { (faceId, faceLbl) ->
                                SettingPill(faceLbl, ambient.clockFace == faceId) { prefs.setAmbient(ambient.copy(clockFace = faceId)) }
                            }
                        }
                    }
                    if (isActive && id == "photos") {
                        Spacer(Modifier.height(8.dp))
                        var immUrl by remember(ambient.immichUrl) { mutableStateOf(ambient.immichUrl) }
                        var immKey by remember(ambient.immichApiKey) { mutableStateOf(ambient.immichApiKey) }
                        var immAlb by remember(ambient.immichAlbumId) { mutableStateOf(ambient.immichAlbumId) }
                        OutlinedTextField(
                            value = immUrl,
                            onValueChange = {
                                val trimmed = it.trim()
                                val urlChanged = trimmed != immUrl.trim()
                                immUrl = it
                                if (urlChanged && immKey.isNotBlank()) {
                                    immKey = ""
                                    prefs.setAmbient(ambient.copy(immichUrl = trimmed, immichApiKey = ""))
                                } else {
                                    prefs.setAmbient(ambient.copy(immichUrl = trimmed))
                                }
                            },
                            label = { Text("Immich Server URL (e.g. http://192.168.1.10:2283)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = immKey,
                            onValueChange = { immKey = it; prefs.setAmbient(ambient.copy(immichApiKey = it.trim())) },
                            label = { Text("Immich API Key") },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                                autoCorrectEnabled = false,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = immAlb,
                            onValueChange = { immAlb = it; prefs.setAmbient(ambient.copy(immichAlbumId = it.trim())) },
                            label = { Text("Immich Album ID (optional — blank = recent photos)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                Modifier.clip(RoundedCornerShape(12.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(12.dp))
                                    .clickable { folderPicker.launch(null) }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                            ) {
                                Text(
                                    if (ambient.localPhotoTreeUri.isBlank()) "Pick Local Photo Folder" else "Local Folder Connected ✓",
                                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                    color = t.ink,
                                )
                            }
                            listOf(15, 30, 60).forEach { s ->
                                SettingPill("${s}s", ambient.photoIntervalSec == s) { prefs.setAmbient(ambient.copy(photoIntervalSec = s)) }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Swallow wake touch", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text("First tap only wakes the screen (no stray presses)", style = WcType.label, color = t.inkMuted)
            }
            Switch(checked = ambient.swallowWakeTouch, onCheckedChange = { prefs.setAmbient(ambient.copy(swallowWakeTouch = it)) })
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Stay awake while music plays", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text("Keeps dashboard on while music plays (turns off Auto Now Playing)", style = WcType.label, color = t.inkMuted)
            }
            Switch(checked = ambient.stayAwakeOnMusic, onCheckedChange = { on -> prefs.setAmbient(ambient.copy(stayAwakeOnMusic = on, wakeOnMusicStart = on, autoNowPlaying = if (on) false else ambient.autoNowPlaying)) })
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Auto full-screen Now Playing", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text("Take over idle screen with album art & controls while music plays", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
            Switch(checked = ambient.autoNowPlaying, onCheckedChange = { on -> prefs.setAmbient(ambient.copy(autoNowPlaying = on, stayAwakeOnMusic = if (on) false else ambient.stayAwakeOnMusic, wakeOnMusicStart = if (on) false else ambient.wakeOnMusicStart)) })
        }
        if (ambient.autoNowPlaying) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Show live synced lyrics on Now Playing", style = WcType.bodySm, color = t.inkMuted, modifier = Modifier.weight(1f))
                Switch(checked = ambient.showLyrics, onCheckedChange = { prefs.setAmbient(ambient.copy(showLyrics = it)) })
            }
        }

        if (showInAppIdleControls) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Auto-start in app while idle", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                    Text(
                        if (ambient.enabled) "Returns to Home and enters Ambient automatically" else "Off — in-app screen stays on dashboard (Android Screen Saver still works)",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = t.inkMuted,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = ambient.enabled,
                    onCheckedChange = { on ->
                        prefs.setAmbient(ambient.copy(enabled = on))
                        onAmbientEnabledChange?.invoke(on)
                    },
                )
            }
            if (ambient.enabled) {
                IdleTimeoutChipsRow(
                    idleTimeoutSec = ambient.idleTimeoutSec,
                    onSelect = { secs -> prefs.setAmbient(ambient.copy(idleTimeoutSec = secs)) },
                )
            }
        }
        val houseApp = ctx.applicationContext as? com.houseconsole.app.HouseApp
        val liveEntities = houseApp?.ha?.entities?.collectAsStateWithLifecycle()?.value ?: emptyMap()
        WallPanelIntelligenceSection(
            ambient = ambient,
            entities = liveEntities,
            deviceLux = houseApp?.tabletSensors?.currentLux(),
            showInAppIdleControls = showInAppIdleControls,
            onUpdate = { next -> prefs.setAmbient(next) },
        )
    }
}

/* -------------------------------------------------------------------------- */
/* 24-HOUR BRIGHTNESS & VOLUME CURVE EDITOR                                   */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KioskCurvesAndExperienceCards(
    prefs: KioskPreferences,
    onTestGestureAction: (String) -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val brightnessCurve by prefs.brightnessCurve.collectAsStateWithLifecycle()
    val volumeCurve by prefs.volumeCurve.collectAsStateWithLifecycle()
    val gestures by prefs.gestures.collectAsStateWithLifecycle()
    val presence by prefs.presence.collectAsStateWithLifecycle()

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) prefs.setGestures(gestures.copy(clapEnabled = true))
    }
    var pendingCameraAction by remember { mutableStateOf<String?>(null) }
    val camPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val action = pendingCameraAction
        pendingCameraAction = null
        if (ok) {
            val updated = when (action) {
                "motion", "face", "motion_or_face" -> presence.copy(enabled = true, wakeMode = action)
                else -> presence.copy(enabled = true, publishHaSensors = true)
            }
            prefs.setPresence(updated)
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, MotionWakeService::class.java)) }
            MotionWakeService.requestSync()
        }
    }

    // 1. Wake & Smart Presence (Touch-only / Motion / Face-to-Wake + HA Sensors)
    val effectiveWakeMode = if (!presence.enabled || !MotionWakeService.isCameraWakeEnabled(presence.wakeMode)) {
        "touch"
    } else {
        presence.wakeMode
    }
    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("WAKE & SMART PRESENCE", style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                Text(
                    if (effectiveWakeMode == "touch" && !presence.publishHaSensors) {
                        "Touch to wake — front camera off"
                    } else if (presence.enabled) {
                        "Front-camera wake & Home Assistant tablet sensors"
                    } else {
                        "Touch to wake — camera presence & sensors off"
                    },
                    style = WcType.bodySm,
                    color = if (presence.enabled) t.ink else t.inkMuted,
                )
            }
            Switch(
                checked = presence.enabled,
                onCheckedChange = { on ->
                    prefs.setPresence(presence.copy(enabled = on))
                    if (!on) {
                        runCatching { ctx.stopService(Intent(ctx, MotionWakeService::class.java)) }
                    } else if ((MotionWakeService.isCameraWakeEnabled(presence.wakeMode) || presence.publishHaSensors) && KioskLockManager.hasCameraPermission(ctx)) {
                        runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, MotionWakeService::class.java)) }
                        MotionWakeService.requestSync()
                    }
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        Text("Wake / unlock screen on:", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "touch" to "Touch only",
                "motion" to "Motion",
                "face" to "Face looking only",
                "motion_or_face" to "Motion or Face",
            ).forEach { (id, lbl) ->
                SettingPill(lbl, effectiveWakeMode == id) {
                    if (id == "touch") {
                        prefs.setPresence(presence.copy(wakeMode = "touch"))
                        if (!presence.publishHaSensors) {
                            runCatching { ctx.stopService(Intent(ctx, MotionWakeService::class.java)) }
                        } else {
                            MotionWakeService.requestSync()
                        }
                    } else if (!KioskLockManager.hasCameraPermission(ctx)) {
                        pendingCameraAction = id
                        camPermission.launch(Manifest.permission.CAMERA)
                    } else {
                        prefs.setPresence(presence.copy(enabled = true, wakeMode = id))
                        runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, MotionWakeService::class.java)) }
                        MotionWakeService.requestSync()
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            when (effectiveWakeMode) {
                "touch" -> "Tap the screen to unlock Ambient — front camera stays off and ignores motion/faces."
                "face" -> "Ignores walk-bys — only wakes when someone looks directly at the tablet."
                "motion_or_face" -> "Wakes automatically on movement or when someone looks at the tablet."
                else -> "Wakes automatically when movement is detected near the tablet."
            },
            style = WcType.bodySm.copy(fontSize = 11.5.sp),
            color = t.inkMuted,
        )
        if (presence.enabled) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Publish tablet sensors to Home Assistant", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                    val slug = TabletSensorPublisher.sanitizeDeviceSlug(presence.deviceSlug.ifBlank { Build.MODEL })
                    Text("Exposes motion, face, screen, battery & lux as house_console_${slug}_*", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                }
                Switch(
                    checked = presence.publishHaSensors,
                    onCheckedChange = { on ->
                        if (on && !KioskLockManager.hasCameraPermission(ctx)) {
                            pendingCameraAction = "sensors"
                            camPermission.launch(Manifest.permission.CAMERA)
                        } else {
                            prefs.setPresence(presence.copy(publishHaSensors = on))
                            if (on) {
                                runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, MotionWakeService::class.java)) }
                            }
                            MotionWakeService.requestSync()
                        }
                    },
                )
            }
            if (presence.publishHaSensors) {
                Spacer(Modifier.height(8.dp))
                var slugField by remember(presence.deviceSlug) { mutableStateOf(presence.deviceSlug) }
                OutlinedTextField(
                    value = slugField,
                    onValueChange = { slugField = it; prefs.setPresence(presence.copy(deviceSlug = it)) },
                    label = { Text("Device sensor name (default: ${Build.MODEL})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    Spacer(Modifier.height(14.dp))

    // 3. 24-Hour Brightness & Volume Curves
    CurveEditorCard(
        title = "24-HOUR BRIGHTNESS CURVE",
        subtitle = "Smoothly dims the screen overnight and brightens for daylight",
        config = brightnessCurve,
        accent = Color(0xFFDF840C),
        presets = listOf(
            "Balanced Wall" to KioskCurveConfig.defaultBrightnessPoints(),
            "Bedroom Dim" to listOf(CurvePoint(0, 6), CurvePoint(7, 20), CurvePoint(10, 65), CurvePoint(18, 40), CurvePoint(21, 10)),
            "Bright Kitchen" to listOf(CurvePoint(0, 20), CurvePoint(6, 55), CurvePoint(9, 95), CurvePoint(19, 80), CurvePoint(22, 30)),
        ),
        onChange = { prefs.setBrightnessCurve(it) },
    )

    Spacer(Modifier.height(14.dp))

    CurveEditorCard(
        title = "24-HOUR VOLUME CURVE",
        subtitle = "Automatically lowers media & alert volume late at night",
        config = volumeCurve,
        accent = t.accent,
        presets = listOf(
            "Default" to KioskCurveConfig.defaultVolumePoints(),
            "Quiet Nights" to listOf(CurvePoint(0, 10), CurvePoint(7, 45), CurvePoint(12, 70), CurvePoint(20, 35), CurvePoint(22, 12)),
        ),
        onChange = { prefs.setVolumeCurve(it) },
    )

    Spacer(Modifier.height(14.dp))

    // 4. Touch & Clap Quick Gestures
    val gestureActions = listOf(
        "none" to "Off",
        "ambient" to "Ambient Screen",
        "security" to "Security Wall",
        "timers" to "Timers & Alarms",
        "one_button" to "One Button",
        "all_lights_off" to "All Lights Off",
        "bedtime" to "Bedtime Sweep",
    )
    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("QUICK TOUCH & CLAP GESTURES", style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                Text("Multi-finger shortcuts anywhere in the app", style = WcType.bodySm, color = t.ink)
            }
            Switch(checked = gestures.enabled, onCheckedChange = { prefs.setGestures(gestures.copy(enabled = it)) })
        }
        if (gestures.enabled) {
            Spacer(Modifier.height(10.dp))
            GestureSlotPicker("2-Finger Swipe Down", gestures.twoFingerDown, gestureActions, { prefs.setGestures(gestures.copy(twoFingerDown = it)) }, onTestGestureAction)
            Spacer(Modifier.height(10.dp))
            GestureSlotPicker("2-Finger Swipe Up", gestures.twoFingerUp, gestureActions, { prefs.setGestures(gestures.copy(twoFingerUp = it)) }, onTestGestureAction)
            Spacer(Modifier.height(10.dp))
            GestureSlotPicker("3-Finger Tap", gestures.threeFingerTap, gestureActions, { prefs.setGestures(gestures.copy(threeFingerTap = it)) }, onTestGestureAction)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Double-Clap Trigger (Mic)", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                    Text("Clap twice sharply to fire a quick action while the app is open", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                }
                Switch(
                    checked = gestures.clapEnabled,
                    onCheckedChange = { on ->
                        if (on && ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        } else {
                            prefs.setGestures(gestures.copy(clapEnabled = on))
                        }
                    },
                )
            }
            if (gestures.clapEnabled) {
                Spacer(Modifier.height(8.dp))
                GestureSlotPicker("Double-Clap Action", gestures.clapAction, gestureActions, { prefs.setGestures(gestures.copy(clapAction = it)) }, onTestGestureAction)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CurveEditorCard(
    title: String,
    subtitle: String,
    config: KioskCurveConfig,
    accent: Color,
    presets: List<Pair<String, List<CurvePoint>>>,
    onChange: (KioskCurveConfig) -> Unit,
) {
    val t = LocalWc.current
    val now = ZonedDateTime.now()
    val nowMin = now.hour * 60 + now.minute
    val activePct = CurveInterpolator.evaluate(config.points, nowMin)

    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                Text(subtitle, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
            }
            Switch(checked = config.enabled, onCheckedChange = { onChange(config.copy(enabled = it)) })
        }
        if (config.enabled) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Drag any dot to adjust · Now: $activePct%", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = accent)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { (lbl, pts) ->
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable { onChange(config.copy(points = pts)) }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        ) { Text(lbl, style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted) }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            val sortedPts = remember(config.points) { config.points.sortedBy { it.hour } }
            val latestPts = rememberUpdatedState(sortedPts)
            val latestConfig = rememberUpdatedState(config)
            val latestOnChange = rememberUpdatedState(onChange)
            var dragIndex by remember { mutableStateOf<Int?>(null) }

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(144.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.sunken)
                    .border(1.dp, t.border, RoundedCornerShape(14.dp))
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val pts = latestPts.value
                            val idx = nearestCurvePoint(pts, offset.x, size.width.toFloat())
                            if (idx != null) {
                                val pct = ((1f - (offset.y / size.height.toFloat())) * 100f).roundToInt().coerceIn(5, 100)
                                val next = pts.toMutableList()
                                next[idx] = next[idx].copy(pct = pct)
                                latestOnChange.value(latestConfig.value.copy(points = next))
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { start -> dragIndex = nearestCurvePoint(latestPts.value, start.x, size.width.toFloat()) },
                            onDragEnd = { dragIndex = null },
                            onDragCancel = { dragIndex = null },
                            onDrag = { change, _ ->
                                val idx = dragIndex ?: return@detectDragGestures
                                change.consume()
                                val pts = latestPts.value
                                val pct = ((1f - (change.position.y / size.height.toFloat())) * 100f).roundToInt().coerceIn(5, 100)
                                val next = pts.toMutableList()
                                next[idx] = next[idx].copy(pct = pct)
                                latestOnChange.value(latestConfig.value.copy(points = next))
                            },
                        )
                    },
            ) {
                Canvas(Modifier.fillMaxWidth().height(144.dp).padding(horizontal = 12.dp, vertical = 14.dp)) {
                    val w = size.width
                    val h = size.height
                    // Horizontal grid guides at 25%, 50%, 75%
                    listOf(0.25f, 0.5f, 0.75f).forEach { f ->
                        drawLine(t.border, Offset(0f, h * f), Offset(w, h * f), strokeWidth = 1f)
                    }
                    // Smooth sampled 24h curve path
                    val linePath = Path()
                    val fillPath = Path()
                    val steps = 48
                    for (s in 0..steps) {
                        val min = s * 1440 / steps
                        val pct = CurveInterpolator.evaluate(sortedPts, min)
                        val x = (min / 1440f) * w
                        val y = h * (1f - pct / 100f)
                        if (s == 0) {
                            linePath.moveTo(x, y)
                            fillPath.moveTo(x, h)
                            fillPath.lineTo(x, y)
                        } else {
                            linePath.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                    }
                    fillPath.lineTo(w, h)
                    fillPath.close()
                    drawPath(fillPath, Brush.verticalGradient(listOf(accent.copy(alpha = 0.28f), Color.Transparent)))
                    drawPath(linePath, accent, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))

                    // Current time vertical line
                    val nowX = (nowMin / 1440f) * w
                    drawLine(accent.copy(alpha = 0.45f), Offset(nowX, 0f), Offset(nowX, h), strokeWidth = 1.5.dp.toPx())

                    // Control points
                    sortedPts.forEach { p ->
                        val px = (p.hour / 24f) * w
                        val py = h * (1f - p.pct / 100f)
                        drawCircle(Color.White, 7.dp.toPx(), Offset(px, py))
                        drawCircle(accent, 5.dp.toPx(), Offset(px, py))
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("12a", "6a", "12p", "6p", "12a").forEach { lbl ->
                    Text(lbl, style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim)
                }
            }
        }
    }
}

private fun nearestCurvePoint(points: List<CurvePoint>, touchX: Float, width: Float): Int? {
    if (points.isEmpty() || width <= 1f) return null
    val touchHour = (touchX / width) * 24f
    return points.indices.minByOrNull { abs(points[it].hour - touchHour) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GestureSlotPicker(
    title: String,
    current: String,
    options: List<Pair<String, String>>,
    onPick: (String) -> Unit,
    onTest: (String) -> Unit,
) {
    val t = LocalWc.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, modifier = Modifier.weight(1f))
            if (current != "none") {
                Text("Test", style = WcType.label.copy(fontSize = 10.5.sp), color = t.accent, modifier = Modifier.clickable { onTest(current) })
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (id, lbl) ->
                SettingPill(lbl, current == id) { onPick(id) }
            }
        }
    }
}

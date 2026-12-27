package com.houseconsole.app.kiosk

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Hardware display modes supported by TCL NXTPaper tablets (via `Settings.Secure`). */
enum class NxtpaperMode(
    val styleState: Int,
    val colorActive: Boolean,
    val paperActive: Boolean,
    val defaultLabel: String,
) {
    REGULAR(0, colorActive = false, paperActive = false, defaultLabel = "Regular"),
    COLOR_PAPER(1, colorActive = true, paperActive = false, defaultLabel = "Colour Paper"),
    INK_PAPER(2, colorActive = false, paperActive = true, defaultLabel = "Ink Paper");

    companion object {
        fun fromStyleState(value: Int): NxtpaperMode? = entries.firstOrNull { it.styleState == value }
    }
}

/** Parses a Home Assistant `input_select` / `input_text` state string into a [NxtpaperMode]. */
fun parseNxtpaperMode(raw: String?): NxtpaperMode? {
    val norm = raw?.trim()?.lowercase()
        ?.replace(Regex("[^a-z0-9]+"), " ")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: return null
    return when (norm) {
        "0", "regular", "regular mode", "normal", "normal mode", "standard", "off", "vivid", "default" -> NxtpaperMode.REGULAR
        "1", "color", "colour", "color paper", "colour paper", "color paper mode", "colour paper mode", "colorpaper", "colourpaper" -> NxtpaperMode.COLOR_PAPER
        "2", "ink", "ink paper", "ink paper mode", "inkpaper", "paper", "monochrome", "mono", "bw", "b w", "black and white", "grayscale", "greyscale" -> NxtpaperMode.INK_PAPER
        else -> null
    }
}

/**
 * Auto-discovers a Home Assistant helper controlling NXTPaper mode:
 * matches any `input_select.*` (preferred) or `input_text.*` whose entity ID contains `nxtpaper`.
 */
fun findNxtpaperHelper(entities: Map<String, Entity>): Entity? {
    val candidates = entities.values.filter { e ->
        (e.domain == "input_select" || e.domain == "input_text") &&
            e.id.substringAfter('.').contains("nxtpaper", ignoreCase = true)
    }
    return candidates
        .sortedWith(compareBy<Entity>({ it.domain != "input_select" }, { it.id }))
        .firstOrNull()
}

/** Finds the exact option label from an `input_select`'s `options` list that maps to [mode]. */
fun matchingOptionForMode(options: List<String>, mode: NxtpaperMode): String? =
    options.firstOrNull { parseNxtpaperMode(it) == mode }

/**
 * Silent two-way bridge between Home Assistant (`input_select.*nxtpaper*`) and TCL NXTPaper
 * hardware display modes (`Regular`, `Colour Paper`, `Ink Paper`).
 *
 * Completely inert on non-TCL devices. On TCL NXTPaper tablets, requires one-time ADB grant:
 * `adb shell pm grant com.houseconsole.app android.permission.WRITE_SECURE_SETTINGS`
 */
class TclNxtpaperBridge(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ha: HaSocket,
    private val isWallMode: () -> Boolean = { false },
    private val isUiForeground: () -> Boolean = { false },
) {
    private var watchJob: Job? = null
    private var observer: ContentObserver? = null
    @Volatile private var lastAppWriteMs: Long = 0L
    @Volatile private var lastSeenHaState: String? = null
    @Volatile private var lastObservedHelperId: String? = null
    private val supportedDevice by lazy {
        runCatching { Settings.Secure.getInt(context.contentResolver, KEY_STYLE_STATE, -1) >= 0 }
            .getOrDefault(false)
    }

    fun isSupportedDevice(): Boolean = supportedDevice

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun readHardwareMode(): NxtpaperMode? {
        val cr = context.contentResolver
        val style = runCatching { Settings.Secure.getInt(cr, KEY_STYLE_STATE, -1) }.getOrDefault(-1)
        return NxtpaperMode.fromStyleState(style)
    }

    fun applyHardwareMode(mode: NxtpaperMode): Boolean {
        if (!hasPermission()) {
            Log.w(TAG, "Missing WRITE_SECURE_SETTINGS; cannot switch NXTPaper mode to $mode")
            return false
        }
        val cr = context.contentResolver
        return runCatching {
            lastAppWriteMs = System.currentTimeMillis()
            val colorVal = if (mode.colorActive) 1 else 0
            val paperVal = if (mode.paperActive) 1 else 0
            // Turn off the inactive matrix first, then enable the target mode and update ink style state
            if (!mode.colorActive) {
                Settings.Secure.putInt(cr, KEY_COLOR_ENABLED, 0)
                Settings.Secure.putInt(cr, KEY_COLOR_ACTIVATED, 0)
            }
            if (!mode.paperActive) {
                Settings.Secure.putInt(cr, KEY_PAPER_ENABLED, 0)
                Settings.Secure.putInt(cr, KEY_PAPER_ACTIVATED, 0)
            }
            if (mode.colorActive) {
                Settings.Secure.putInt(cr, KEY_COLOR_ENABLED, colorVal)
                Settings.Secure.putInt(cr, KEY_COLOR_ACTIVATED, colorVal)
            }
            if (mode.paperActive) {
                Settings.Secure.putInt(cr, KEY_PAPER_ENABLED, paperVal)
                Settings.Secure.putInt(cr, KEY_PAPER_ACTIVATED, paperVal)
            }
            Settings.Secure.putInt(cr, KEY_STYLE_STATE, mode.styleState)
            Log.i(TAG, "Switched TCL NXTPaper mode -> ${mode.defaultLabel} (style=${mode.styleState})")
            true
        }.onFailure { err ->
            Log.w(TAG, "Failed writing TCL NXTPaper mode $mode: ${err.message}")
        }.getOrDefault(false)
    }

    fun syncDemand() {
        if (BackgroundLoopPolicy.shouldRunNxtpaperBridge(isSupportedDevice(), isWallMode(), isUiForeground())) {
            start()
        } else {
            stop()
        }
    }

    fun stop() {
        watchJob?.cancel()
        watchJob = null
        observer?.let { obs ->
            runCatching { context.contentResolver.unregisterContentObserver(obs) }
        }
        observer = null
    }

    fun start() {
        if (watchJob != null) return
        if (!BackgroundLoopPolicy.shouldRunNxtpaperBridge(isSupportedDevice(), isWallMode(), isUiForeground())) return
        Log.i(TAG, "TCL NXTPaper device detected (WRITE_SECURE_SETTINGS=${hasPermission()})")

        watchJob = scope.launch {
            ha.entities.collect { entities ->
                val helper = findNxtpaperHelper(entities) ?: return@collect
                val rawState = helper.state
                if (helper.id == lastObservedHelperId && rawState == lastSeenHaState) return@collect
                val desired = parseNxtpaperMode(rawState) ?: return@collect
                val current = readHardwareMode()
                if (current == desired || applyHardwareMode(desired)) {
                    lastObservedHelperId = helper.id
                    lastSeenHaState = rawState
                }
            }
        }

        val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                if (System.currentTimeMillis() - lastAppWriteMs < 1_500L) return
                val hwMode = readHardwareMode() ?: return
                val helper = findNxtpaperHelper(ha.entities.value) ?: return
                if (parseNxtpaperMode(helper.state) == hwMode) return
                if (helper.domain == "input_select") {
                    val opt = matchingOptionForMode(helper.strings("options"), hwMode) ?: return
                    lastSeenHaState = opt
                    scope.launch {
                        runCatching {
                            ha.callService(
                                "input_select",
                                "select_option",
                                helper.id,
                                JsonObject(mapOf("option" to JsonPrimitive(opt))),
                            )
                        }
                    }
                } else if (helper.domain == "input_text") {
                    val label = hwMode.defaultLabel
                    lastSeenHaState = label
                    scope.launch {
                        runCatching {
                            ha.callService(
                                "input_text",
                                "set_value",
                                helper.id,
                                JsonObject(mapOf("value" to JsonPrimitive(label))),
                            )
                        }
                    }
                }
            }
        }
        observer = obs
        runCatching {
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(KEY_STYLE_STATE),
                false,
                obs,
            )
        }
    }

    companion object {
        private const val TAG = "TclNxtpaperBridge"
        private const val KEY_STYLE_STATE = "nxtpaper_ink_style_state"
        private const val KEY_COLOR_ENABLED = "tct_ink_mode_color_enabled"
        private const val KEY_COLOR_ACTIVATED = "tct_ink_mode_color_activated"
        private const val KEY_PAPER_ENABLED = "tct_ink_mode_paper_enabled"
        private const val KEY_PAPER_ACTIVATED = "tct_ink_mode_paper_activated"
    }
}

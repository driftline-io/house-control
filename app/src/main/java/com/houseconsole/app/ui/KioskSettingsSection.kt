package com.houseconsole.app.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.houseconsole.app.kiosk.KioskLockManager
import com.houseconsole.app.kiosk.KioskPreferences
import kotlinx.coroutines.delay

/**
 * Kiosk Mode settings section inside SettingsPage.
 *
 * - Default OFF (phone safe): no Lock Task, no HOME alias, no camera prompt, no background services.
 * - Toggling ON requests CAMERA permission if needed, enables `KioskHomeAlias`, enters Lock Task
 *   (full Device Owner lockdown if provisioned, else Standard Screen Pinning), and starts `MotionWakeService`.
 * - Toggling OFF cleanly exits Lock Task, disables `KioskHomeAlias`, stops `MotionWakeService`,
 *   and cancels any pending YouTube Music auto-return timer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KioskSettingsSection(
    prefs: KioskPreferences,
    onLaunchYouTubeMusic: () -> Unit = {},
    onLaunchHomeAssistant: (() -> Unit)? = null,
    onTestGestureAction: (String) -> Unit = {},
) {
    val t = LocalWc.current
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current

    val enabled by prefs.enabled.collectAsStateWithLifecycle()
    val keepScreenOn by prefs.keepScreenOn.collectAsStateWithLifecycle()
    val pinApp by prefs.pinApp.collectAsStateWithLifecycle()
    val screenHealth by prefs.screenHealth.collectAsStateWithLifecycle()
    var status by remember { mutableStateOf(KioskLockManager.status(context)) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var hasAdminPin by remember { mutableStateOf(prefs.hasAdminPin()) }
    var showSetPinDialog by remember { mutableStateOf(false) }
    var pendingAdminAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun runWithAdminPinIfSet(action: () -> Unit) {
        if (prefs.hasAdminPin()) pendingAdminAction = action else action()
    }

    fun refreshStatus() {
        status = KioskLockManager.status(context)
    }

    LaunchedEffect(enabled) {
        refreshStatus()
    }

    LaunchedEffect(feedback) {
        if (feedback != null) {
            delay(3500)
            feedback = null
        }
    }

    // Refresh Device Owner / Lock Task / Notification Listener / Camera permission on resume
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshStatus()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val act = activity ?: return@rememberLauncherForActivityResult
        KioskLockManager.enableKioskMode(act)
        refreshStatus()
        if (!granted) {
            feedback = "Kiosk Mode enabled (camera denied — motion wake paused)"
        }
    }

    WcCard(padding = 20.dp) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text("KIOSK MODE", style = WcType.label.copy(fontSize = 13.sp), color = t.inkMuted)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Enable Kiosk Mode",
                    style = WcType.body.copy(fontWeight = FontWeight.Medium),
                    color = t.ink,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = enabled,
                onCheckedChange = { turnOn ->
                    val act = activity ?: return@Switch
                    if (turnOn) {
                        if (KioskLockManager.hasCameraPermission(act)) {
                            KioskLockManager.enableKioskMode(act)
                            refreshStatus()
                        } else {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    } else {
                        runWithAdminPinIfSet {
                            KioskLockManager.disableKioskMode(act)
                            refreshStatus()
                        }
                    }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = t.accent,
                    uncheckedThumbColor = t.inkMuted,
                    uncheckedTrackColor = t.sunken,
                ),
            )
        }

        Spacer(Modifier.height(10.dp))

        // Subtle mode status indicator
        val modeLabel = when {
            pinApp && status.isDeviceOwner -> "Device Owner (Full Lockdown)"
            pinApp -> "Screen Pinning"
            keepScreenOn -> "Always-On Wall Mode"
            else -> "Wall Tablet Mode"
        }
        val stateSuffix = when {
            !enabled -> "Off"
            pinApp && !status.isLockTaskActive -> "Pending lock"
            else -> "Active"
        }
        val dotColor = when {
            !enabled -> t.inkMuted.copy(alpha = 0.45f)
            !pinApp || status.isLockTaskActive -> t.accent2
            else -> t.accent
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(8.dp))
            Text(
                "$modeLabel · $stateSuffix",
                style = WcType.bodySm,
                color = if (enabled) t.ink else t.inkMuted,
            )
        }

        if (enabled) {
            Spacer(Modifier.height(8.dp))
            val motionText = if (status.hasCameraPermission) "Motion wake on" else "Camera permission needed for motion wake"
            val mediaText = if (status.hasNotificationListener) "YT Music monitor ready" else "Notification access needed for YT Music auto-return"
            Text("$motionText · $mediaText", style = WcType.bodySm, color = t.inkMuted)

            Spacer(Modifier.height(12.dp))
            KioskSubToggle(
                title = "Keep screen always on",
                subtitle = "Prevents Android sleep; Ambient Mode manages idle dimming.",
                checked = keepScreenOn,
                onCheckedChange = { on ->
                    val act = activity ?: return@KioskSubToggle
                    KioskLockManager.setKeepScreenOn(act, on)
                    refreshStatus()
                },
            )
            KioskSubToggle(
                title = "Screen health & burn-in care",
                subtitle = "Pixel-shift, idle Ambient dim, mode cycling & hourly refresh sweep.",
                checked = screenHealth,
                onCheckedChange = { on -> prefs.setScreenHealth(on) },
            )
            KioskSubToggle(
                title = "Pin / lock app to screen",
                subtitle = "Optional Android Screen Pinning (leave off when using Wall Launcher).",
                checked = pinApp,
                onCheckedChange = { on ->
                    val act = activity ?: return@KioskSubToggle
                    if (!on) {
                        runWithAdminPinIfSet {
                            KioskLockManager.setPinApp(act, false)
                            refreshStatus()
                        }
                    } else {
                        KioskLockManager.setPinApp(act, true)
                        refreshStatus()
                    }
                },
            )

            if (status.isLockTaskActive) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "Screen lock blocks the notification shade & other apps while active — toggle Pin off here to exit.",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = t.inkMuted,
                )
            }
        }

        feedback?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Text(msg, style = WcType.bodySm, color = t.accent)
        }

        if (enabled || !status.hasNotificationListener) {
            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (enabled) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .clickable { onLaunchYouTubeMusic() }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("youtube-music", t.ink, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("YouTube Music", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                    }
                    if (onLaunchHomeAssistant != null) {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.sunken)
                                .clickable { onLaunchHomeAssistant() }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon("home-automation", t.ink, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Home Assistant", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                        }
                    }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .clickable {
                                val act = activity ?: return@clickable
                                runWithAdminPinIfSet { KioskLockManager.openAndroidSettings(act) }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("cog", t.inkMuted, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Android Settings", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.inkMuted)
                    }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (hasAdminPin) t.accent.copy(alpha = 0.16f) else t.sunken)
                            .clickable {
                                if (hasAdminPin) {
                                    runWithAdminPinIfSet { showSetPinDialog = true }
                                } else {
                                    showSetPinDialog = true
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("lock", if (hasAdminPin) t.accent else t.inkMuted, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (hasAdminPin) "Admin PIN: On" else "Set Admin PIN",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                            color = if (hasAdminPin) t.accent else t.inkMuted,
                        )
                    }
                }
                if (!status.hasNotificationListener) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .clickable {
                                runWithAdminPinIfSet {
                                    val act = activity
                                    val opened = if (act != null) {
                                        KioskLockManager.openNotificationAccessSettings(act)
                                    } else {
                                        runCatching {
                                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                            true
                                        }.getOrDefault(false)
                                    }
                                    if (!opened) {
                                        feedback = "Couldn't open Notification Access — open Android Settings → Notifications → Notification read, reply & control"
                                    }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("cog", t.ink, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Notification access", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(14.dp))
    KioskCurvesAndExperienceCards(
        prefs = prefs,
        onTestGestureAction = onTestGestureAction,
    )

    if (showSetPinDialog) {
        var newPin by remember { mutableStateOf("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showSetPinDialog = false },
            title = { Text(if (hasAdminPin) "Change or Clear Admin PIN" else "Set Kiosk Admin PIN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Protects disabling Kiosk Mode, unpinning, and opening Android Settings on wall tablets.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = newPin,
                        onValueChange = { newPin = it.filter(Char::isDigit).take(8) },
                        label = { Text("4–8 digit PIN") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                            autoCorrectEnabled = false,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = newPin.length in 4..8,
                    onClick = {
                        prefs.setAdminPin(newPin)
                        hasAdminPin = prefs.hasAdminPin()
                        showSetPinDialog = false
                        feedback = "Kiosk Admin PIN saved"
                    },
                ) { Text("Save PIN") }
            },
            dismissButton = {
                Row {
                    if (hasAdminPin) {
                        androidx.compose.material3.TextButton(onClick = {
                            prefs.setAdminPin(null)
                            hasAdminPin = false
                            showSetPinDialog = false
                            feedback = "Kiosk Admin PIN cleared"
                        }) { Text("Clear PIN") }
                    }
            androidx.compose.material3.TextButton(onClick = { showSetPinDialog = false }) { Text("Cancel") }
                }
            },
        )
    }

    pendingAdminAction?.let { action ->
        AdminPinVerifyDialog(
            prefs = prefs,
            onDismiss = { pendingAdminAction = null },
            onVerified = {
                pendingAdminAction = null
                action()
            },
        )
    }
}

/** Shared Kiosk Admin PIN prompt enforcing lockout protection across Settings and Kiosk controls. */
@Composable
internal fun AdminPinVerifyDialog(
    prefs: KioskPreferences,
    onDismiss: () -> Unit,
    onVerified: () -> Unit,
) {
    val t = LocalWc.current
    var entered by remember { mutableStateOf("") }
    var pinFeedback by remember { mutableStateOf<String?>(null) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Enter Kiosk Admin PIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = entered,
                    onValueChange = { entered = it.filter(Char::isDigit).take(8); pinFeedback = null },
                    label = { Text("Admin PIN") },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                        autoCorrectEnabled = false,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                pinFeedback?.let { msg -> Text(msg, style = WcType.bodySm, color = t.alert) }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                when (val res = prefs.verifyAdminPinResult(entered)) {
                    KioskPreferences.PinVerifyResult.Success -> onVerified()
                    is KioskPreferences.PinVerifyResult.Wrong -> {
                        pinFeedback = if (res.attemptsRemainingBeforeLockout > 0) {
                            "Incorrect Admin PIN (${res.attemptsRemainingBeforeLockout} attempts left)"
                        } else {
                            "Incorrect Admin PIN"
                        }
                        entered = ""
                    }
                    is KioskPreferences.PinVerifyResult.Locked -> {
                        pinFeedback = "Too many attempts · try again in ${res.remainingSeconds}s"
                        entered = ""
                    }
                }
            }) { Text("Unlock") }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun KioskSubToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val t = LocalWc.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            Text(subtitle, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = t.accent,
                uncheckedThumbColor = t.inkMuted,
                uncheckedTrackColor = t.sunken,
            ),
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

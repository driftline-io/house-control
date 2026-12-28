package com.houseconsole.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import java.util.Locale

/**
 * Extracted tablet admin PIN and settings dialog flow from [MainLauncherActivity]
 * to keep each launcher source file focused and under the line-count gate.
 */
internal class LauncherAdminDialogs(
    private val activity: Activity,
    private val onDialogStateChanged: (open: Boolean) -> Unit,
    private val onTimerUpdated: () -> Unit,
) {
    private var openAdminDialogs = 0

    fun showAdminMenu() {
        if (LauncherPrefs.hasAdminPin(activity)) {
            promptAdminPin { showAdminMenuUnlocked() }
        } else {
            showAdminMenuUnlocked()
        }
    }

    private fun openAdminDialog(builder: AlertDialog.Builder) {
        openAdminDialogs += 1
        onDialogStateChanged(openAdminDialogs > 0)
        builder.setOnDismissListener {
            openAdminDialogs = (openAdminDialogs - 1).coerceAtLeast(0)
            onDialogStateChanged(openAdminDialogs > 0)
        }.show()
    }

    private fun promptAdminPin(onUnlocked: () -> Unit) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Enter Admin PIN"
        }
        openAdminDialog(
            AlertDialog.Builder(activity)
                .setTitle("Tablet Admin PIN")
                .setView(input)
                .setPositiveButton("Unlock") { _, _ ->
                    val candidate = input.text.toString()
                    LauncherPrefs.verifyAdminPinAsync(activity, candidate) { err ->
                        if (activity.isFinishing || activity.isDestroyed) return@verifyAdminPinAsync
                        if (err == null) {
                            onUnlocked()
                        } else {
                            Toast.makeText(activity, err, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton("Cancel", null),
        )
    }

    private fun showSetAdminPinDialog() {
        val hasPin = LauncherPrefs.hasAdminPin(activity)
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "4–8 digit PIN (leave blank to clear)"
        }
        openAdminDialog(
            AlertDialog.Builder(activity)
                .setTitle(if (hasPin) "Change / Clear Admin PIN" else "Set Tablet Admin PIN")
                .setView(input)
                .setPositiveButton("Save") { _, _ ->
                    val raw = input.text.toString().trim()
                    if (raw.isEmpty()) {
                        LauncherPrefs.setAdminPinAsync(activity, null) { ok ->
                            if (activity.isFinishing || activity.isDestroyed) return@setAdminPinAsync
                            Toast.makeText(
                                activity,
                                if (ok) "Admin PIN cleared" else "Failed to clear PIN",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    } else if (raw.length in 4..8 && raw.all(Char::isDigit)) {
                        LauncherPrefs.setAdminPinAsync(activity, raw) { ok ->
                            if (activity.isFinishing || activity.isDestroyed) return@setAdminPinAsync
                            Toast.makeText(
                                activity,
                                if (ok) "Admin PIN saved" else "Keystore unavailable — PIN not saved",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    } else {
                        Toast.makeText(activity, "Enter 4–8 digits", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null),
        )
    }

    private fun showAdminMenuUnlocked() {
        val idleSec = LauncherPrefs.idleSeconds(activity)
        val idleLabel = if (idleSec <= 0) "Off" else "${idleSec}s"
        val autoOther = LauncherPrefs.returnFromOtherApps(activity)
        val serviceLive = WallIdleService.isRunning
        val waitMusic = LauncherPrefs.waitWhileMusicPlays(activity)
        val hasPin = LauncherPrefs.hasAdminPin(activity)

        val items = arrayOf(
            "All Installed Apps…",
            "Open Home Assistant",
            "Open Android Settings",
            "Open Play Store",
            "Idle auto-open timer: $idleLabel",
            "Auto-return from other apps: ${if (autoOther && serviceLive) "On" else if (autoOther) "Needs Accessibility" else "Off"}",
            "Stay in YouTube Music while audio plays: ${if (waitMusic) "On" else "Off"}",
            "Default Home App Settings",
            "Admin PIN: ${if (hasPin) "Set (change/clear)" else "Off (set PIN)"}",
        )

        openAdminDialog(
            AlertDialog.Builder(activity)
                .setTitle("Tablet Admin")
                .setItems(items) { _, which ->
                    when (which) {
                        0 -> showAllAppsDialog()
                        1 -> {
                            if (!LauncherPrefs.launchPackage(activity, LauncherPrefs.PKG_HOME_ASSISTANT)) {
                                Toast.makeText(activity, "Home Assistant isn't installed", Toast.LENGTH_SHORT).show()
                            }
                        }
                        2 -> runCatching { activity.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                        3 -> LauncherPrefs.launchPackage(activity, LauncherPrefs.PKG_PLAY_STORE)
                        4 -> showIdleTimerPicker()
                        5 -> {
                            if (!WallIdleService.isRunning) {
                                LauncherPrefs.setReturnFromOtherApps(activity, true)
                                runCatching { activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                                Toast.makeText(activity, "Enable \"Wall Launcher Auto-Return\" in Accessibility", Toast.LENGTH_LONG).show()
                            } else {
                                LauncherPrefs.setReturnFromOtherApps(activity, !autoOther)
                                Toast.makeText(
                                    activity,
                                    if (!autoOther) "Auto-return from other apps enabled" else "Auto-return from other apps disabled",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                        6 -> {
                            LauncherPrefs.setWaitWhileMusicPlays(activity, !waitMusic)
                            Toast.makeText(
                                activity,
                                if (!waitMusic) "Will stay in YouTube Music while audio plays" else "Will return to House Control after idle even while playing",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                        7 -> runCatching { activity.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
                        8 -> showSetAdminPinDialog()
                    }
                }
                .setNegativeButton("Close", null),
        )
    }

    private fun showAllAppsDialog() {
        val pm = activity.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(query, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == activity.packageName) return@mapNotNull null
                val label = ri.loadLabel(pm).toString().takeIf { it.isNotBlank() } ?: pkg
                label to pkg
            }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase(Locale.getDefault()) }

        if (apps.isEmpty()) {
            Toast.makeText(activity, "No other apps found", Toast.LENGTH_SHORT).show()
            return
        }
        openAdminDialog(
            AlertDialog.Builder(activity)
                .setTitle("All Installed Apps (${apps.size})")
                .setItems(apps.map { it.first }.toTypedArray()) { _, which ->
                    LauncherPrefs.launchPackage(activity, apps[which].second)
                }
                .setNegativeButton("Close", null),
        )
    }

    private fun showIdleTimerPicker() {
        val options = listOf(15 to "15 seconds", 30 to "30 seconds (Recommended)", 60 to "60 seconds", 120 to "2 minutes", 0 to "Off")
        val cur = LauncherPrefs.idleSeconds(activity)
        val checked = options.indexOfFirst { it.first == cur }.coerceAtLeast(0)
        openAdminDialog(
            AlertDialog.Builder(activity)
                .setTitle("Auto-open House Control after idle")
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), checked) { dlg, which ->
                    LauncherPrefs.setIdleSeconds(activity, options[which].first)
                    onTimerUpdated()
                    dlg.dismiss()
                }
                .setNegativeButton("Cancel", null),
        )
    }
}

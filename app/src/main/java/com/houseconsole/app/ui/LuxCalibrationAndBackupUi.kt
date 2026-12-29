package com.houseconsole.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AmbientSettings
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.AppConfigStore
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.SharedHomeConfig
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaLatterClient
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.core.ha.HouseControlLatterProtocol
import com.houseconsole.core.ha.PortableHouseholdBackup
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/**
 * UI components for 7-day recorder lux auto-calibration,
 * #2 (Native Home Assistant Repairs health audit), and #3 (Portable backup/restore
 * with an inline "Download backup first" safety step).
 */
object LuxCalibrationAndBackupUi {
    val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
}

@Composable
internal fun LuxAutoCalibrateButton(
    targetLuxEntityId: String,
    ambient: AmbientSettings,
    ha: HaSocket?,
    onApply: (AmbientSettings) -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    var calibrating by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    Spacer(Modifier.height(8.dp))
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(if (calibrating || targetLuxEntityId.isBlank() || ha == null) t.sunken else t.accent.copy(alpha = 0.14f))
                .border(1.dp, if (calibrating) t.border else t.accent.copy(alpha = 0.5f), RoundedCornerShape(50))
                .clickable(enabled = !calibrating && targetLuxEntityId.isNotBlank() && ha != null) {
                    val socket = ha ?: return@clickable
                    calibrating = true
                    status = null
                    scope.launch {
                        val res = HaLatterClient.calibrateLuxThresholds(socket, targetLuxEntityId, days = 7)
                        calibrating = false
                        status = if (res.ok) {
                            onApply(
                                ambient.copy(
                                    luxEntityId = targetLuxEntityId,
                                    enterDarkBelowLux = res.enterBelowLux,
                                    exitDarkAboveLux = res.exitAboveLux,
                                ),
                            )
                            "Calibrated (${res.summary})"
                        } else {
                            res.summary
                        }
                    }
                }
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (calibrating) {
                    CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.8.dp, color = t.accent)
                    Spacer(Modifier.width(6.dp))
                } else {
                    MdiIcon("chart-line", t.accent, Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    if (targetLuxEntityId.isBlank()) "Pick an HA lux sensor to auto-calibrate" else "Auto-calibrate 7d lux",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    color = if (targetLuxEntityId.isBlank() || ha == null) t.inkMuted else t.accent,
                )
            }
        }
        val enterTxt = if (ambient.enterDarkBelowLux % 1f == 0f) ambient.enterDarkBelowLux.toInt().toString() else "%.1f".format(java.util.Locale.US, ambient.enterDarkBelowLux)
        val exitTxt = if (ambient.exitDarkAboveLux % 1f == 0f) ambient.exitDarkAboveLux.toInt().toString() else "%.1f".format(java.util.Locale.US, ambient.exitDarkAboveLux)
        Text("<= $enterTxt / >= $exitTxt lx", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
    }
    status?.let { msg ->
        Spacer(Modifier.height(4.dp))
        Text(msg, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.accent)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PortableBackupSettingsCard(
    ha: HaSocket,
    appConfig: AppConfig,
    configStore: AppConfigStore,
    onRunProtected: (() -> Unit) -> Unit,
    onPushConfigToHa: (suspend () -> Result<Unit>)? = null,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val clipboard = remember(ctx) { ctx.getSystemService(ClipboardManager::class.java) }
    val scope = rememberCoroutineScope()
    val app = ctx.applicationContext as? com.houseconsole.app.HouseApp

    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var repairsIssues by remember { mutableStateOf<List<HouseControlLatterProtocol.RepairIssueSnapshot>?>(null) }
    var pendingExportText by remember { mutableStateOf<String?>(null) }
    var exportPromptMode by remember { mutableStateOf<String?>(null) } // "download" | "copy"
    var exportPassphrase by remember { mutableStateOf("") }
    var exportPassphraseError by remember { mutableStateOf<String?>(null) }
    var restoreOpen by remember { mutableStateOf(false) }
    var restoreDraft by remember { mutableStateOf("") }
    var restorePassphrase by remember { mutableStateOf("") }
    var restoreError by remember { mutableStateOf<String?>(null) }
    var downloadedFirst by remember { mutableStateOf(false) }

    val createBackupDoc = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val txt = pendingExportText
        pendingExportText = null
        if (uri != null && !txt.isNullOrBlank()) {
            runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(txt.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                downloadedFirst = true
                statusText = "Saved portable backup JSON (${txt.length} chars)."
            }.onFailure { err ->
                statusText = "Save failed: ${err.message}"
            }
        }
    }

    suspend fun buildBackupText(): String {
        val ambObj = runCatching {
            val cleanAmb = app?.kioskPrefs?.ambient?.value?.copy(immichApiKey = "")
            cleanAmb?.let { LuxCalibrationAndBackupUi.json.encodeToJsonElement(AmbientSettings.serializer(), it).jsonObject }
        }.getOrNull()
        val fpObj = runCatching {
            val fp = app?.positioning?.profile?.value
            fp?.let { LuxCalibrationAndBackupUi.json.encodeToJsonElement(com.houseconsole.app.positioning.CalibrationProfile.serializer(), it).jsonObject }
        }.getOrNull()
        val envelope = HaLatterClient.exportPortableBackup(ha, appConfig, ambObj, fpObj)
        return LuxCalibrationAndBackupUi.json.encodeToString(JsonObject.serializer(), envelope)
    }

    WcCard(padding = 20.dp) {
        Text("PORTABLE BACKUP & HA REPAIRS", style = WcType.label.copy(fontSize = 13.sp), color = t.inkMuted)
        Spacer(Modifier.height(6.dp))
        Text(
            "Export household rules, entity mappings & BLE fusion config (`house_control.backup.v1` without tokens or secrets), or sync missing-entity diagnostics into Home Assistant's native Repairs registry.",
            style = WcType.bodySm,
            color = t.inkMuted,
        )
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChipBtn("Download Backup", "download", enabled = !busy) {
                onRunProtected {
                    exportPassphrase = ""
                    exportPassphraseError = null
                    exportPromptMode = "download"
                }
            }
            ActionChipBtn("Copy Backup", "content-copy", enabled = !busy) {
                onRunProtected {
                    exportPassphrase = ""
                    exportPassphraseError = null
                    exportPromptMode = "copy"
                }
            }
            ActionChipBtn("Restore Backup…", "restore", enabled = !busy) {
                onRunProtected {
                    restorePassphrase = ""
                    restoreError = null
                    restoreOpen = true
                }
            }
            ActionChipBtn("Audit HA Repairs", "wrench-outline", enabled = !busy) {
                busy = true
                scope.launch {
                    val (issues, err) = HaLatterClient.auditHaRepairs(ha)
                    busy = false
                    repairsIssues = issues
                    statusText = err ?: if (issues.isEmpty()) {
                        "Home Assistant Repairs audit passed — 0 issues."
                    } else {
                        "Synced ${issues.size} issue(s) to HA Settings → System → Repairs."
                    }
                }
            }
        }

        statusText?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Text(msg, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.accent)
        }

        repairsIssues?.takeIf { it.isNotEmpty() }?.let { list ->
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                list.take(6).forEach { issue ->
                    val tint = if (issue.severity == "error") t.alert else Color(0xFFD97706)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(tint.copy(alpha = 0.1f))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("alert-circle-outline", tint, Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(issue.summary, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.ink)
                    }
                }
            }
        }
    }

    if (exportPromptMode != null) {
        val mode = exportPromptMode!!
        Dialog(onDismissRequest = { exportPromptMode = null }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(t.surface)
                    .border(1.dp, t.border, RoundedCornerShape(22.dp))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(if (mode == "copy") "Copy Household Backup" else "Download Household Backup", style = WcType.headlineSm, color = t.ink)
                Text(
                    "Optional: enter an 8+ character passphrase to encrypt with AES-256-GCM (${PortableHouseholdBackup.SCHEMA_ENC_V1}). Leave blank for plain JSON.",
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
                OutlinedTextField(
                    value = exportPassphrase,
                    onValueChange = { exportPassphrase = it; exportPassphraseError = null },
                    label = { Text("Encryption passphrase (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                exportPassphraseError?.let { Text(it, style = WcType.bodySm, color = t.alert) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { exportPromptMode = null }) { Text("Cancel") }
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            if (exportPassphrase.isNotEmpty() && exportPassphrase.length < 8) {
                                exportPassphraseError = "Use at least 8 characters or leave blank."
                                return@TextButton
                            }
                            busy = true
                            val pass = exportPassphrase
                            exportPromptMode = null
                            scope.launch {
                                val raw = buildBackupText()
                                val outRes = if (pass.isNotEmpty()) {
                                    runCatching { PortableHouseholdBackup.encryptEnvelope(raw, pass) }
                                } else Result.success(raw)
                                busy = false
                                outRes.onSuccess { out ->
                                    if (mode == "copy") {
                                        clipboard?.setPrimaryClip(ClipData.newPlainText("House Control Backup", out))
                                        downloadedFirst = true
                                        statusText = if (pass.isNotEmpty()) "Copied encrypted backup (${out.length} chars)." else "Copied portable backup JSON (${out.length} chars)."
                                    } else {
                                        pendingExportText = out
                                        val fname = if (pass.isNotEmpty()) "house-control-backup.enc.json" else "house-control-backup.json"
                                        createBackupDoc.launch(fname)
                                    }
                                }.onFailure { err ->
                                    statusText = "Export failed: ${err.message}"
                                }
                            }
                        },
                    ) { Text(if (exportPassphrase.isEmpty()) "Export Plain" else "Encrypt & Export") }
                }
            }
        }
    }

    if (restoreOpen) {
        val isEncryptedDraft = remember(restoreDraft) {
            PortableHouseholdBackup.isEncryptedEnvelope(restoreDraft)
        }
        Dialog(
            onDismissRequest = { restoreOpen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(t.surface)
                    .border(1.dp, t.border, RoundedCornerShape(22.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Restore Household Backup", style = WcType.headlineSm, color = t.ink)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFDF840C).copy(alpha = 0.12f))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Safety check: Download current backup first", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text("Restoring overwrites active schedules, thermostats, and entity mappings.", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = {
                        scope.launch {
                            val txt = buildBackupText()
                            pendingExportText = txt
                            createBackupDoc.launch("house-control-pre-restore-backup.json")
                        }
                    }) { Text("Download first") }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { downloadedFirst = !downloadedFirst },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = downloadedFirst, onCheckedChange = { downloadedFirst = it })
                    Spacer(Modifier.width(4.dp))
                    Text("I saved a backup of my current settings", style = WcType.bodySm, color = t.ink)
                }
                OutlinedTextField(
                    value = restoreDraft,
                    onValueChange = { restoreDraft = it; restoreError = null },
                    label = { Text("Paste backup JSON (${PortableHouseholdBackup.SCHEMA_V1} or .enc.v1)") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp, max = 210.dp),
                )
                if (isEncryptedDraft) {
                    OutlinedTextField(
                        value = restorePassphrase,
                        onValueChange = { restorePassphrase = it; restoreError = null },
                        label = { Text("Decryption passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        restoreDraft = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                        restoreError = null
                    }) {
                        Text("Paste from clipboard")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { restoreOpen = false }) { Text("Cancel") }
                        TextButton(
                            enabled = downloadedFirst && restoreDraft.isNotBlank() && (!isEncryptedDraft || restorePassphrase.isNotEmpty()) && !busy,
                            onClick = {
                                busy = true
                                scope.launch {
                                    val plainRes = if (isEncryptedDraft) {
                                        PortableHouseholdBackup.decryptEnvelope(restoreDraft, restorePassphrase)
                                    } else Result.success(restoreDraft)
                                    if (plainRes.isFailure) {
                                        restoreError = plainRes.exceptionOrNull()?.message ?: "Decryption failed."
                                        busy = false
                                        return@launch
                                    }
                                    val res = HaLatterClient.restorePortableBackup(
                                        ha = ha,
                                        rawJson = plainRes.getOrThrow(),
                                        applyAppSharedConfig = { sharedObj ->
                                            val parsed = runCatching {
                                                LuxCalibrationAndBackupUi.json.decodeFromString(SharedHomeConfig.serializer(), sharedObj.toString())
                                            }.getOrNull()
                                            if (parsed != null) {
                                                configStore.update { it.withSharedHomeConfig(parsed) }
                                            }
                                        },
                                        applyWallAmbient = { ambObj ->
                                            val parsed = runCatching {
                                                LuxCalibrationAndBackupUi.json.decodeFromString(AmbientSettings.serializer(), ambObj.toString())
                                            }.getOrNull()
                                            if (parsed != null && app != null) {
                                                val existingKey = app.kioskPrefs.ambient.value.immichApiKey
                                                app.kioskPrefs.setAmbient(parsed.copy(immichApiKey = existingKey))
                                            }
                                        },
                                        applyRoomFingerprints = { fpObj ->
                                            app?.positioning?.importJson(fpObj.toString())
                                        },
                                    )
                                    res.onSuccess { msg ->
                                        onPushConfigToHa?.invoke()
                                        statusText = msg
                                        restoreOpen = false
                                    }.onFailure { err ->
                                        restoreError = err.message ?: "Restore rejected."
                                    }
                                    busy = false
                                }
                            },
                        ) { Text("Restore") }
                    }
                }
                restoreError?.let { Text(it, style = WcType.bodySm, color = t.alert) }
            }
        }
    }
}

@Composable
private fun ActionChipBtn(label: String, icon: String, enabled: Boolean = true, onClick: () -> Unit) {
    val t = LocalWc.current
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon(icon, t.ink, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = t.ink)
    }
}

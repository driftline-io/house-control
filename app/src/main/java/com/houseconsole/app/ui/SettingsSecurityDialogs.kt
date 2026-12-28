package com.houseconsole.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.houseconsole.app.kiosk.KioskPreferences

@Composable
internal fun SettingsJsonConfigDialog(
    initialJson: String,
    externalError: String?,
    onSaveJson: (String) -> Unit,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    var jsonDraft by remember(initialJson) { mutableStateOf(initialJson) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Entity & App Config (JSON)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Map optional entities (Solar/Battery, EV, Pool, Appliances, Weather/AQI, Broadcast script) or copy/paste your config between devices.",
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = jsonDraft,
                    onValueChange = { jsonDraft = it },
                    modifier = Modifier.fillMaxWidth().height(260.dp),
                    textStyle = WcType.bodySm,
                )
                if (!externalError.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(externalError, style = WcType.bodySm, color = t.alert)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSaveJson(jsonDraft) }) { Text("Save") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onCopy(jsonDraft) }) { Text("Copy") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
internal fun SettingsAdminPinDialog(
    kioskPrefs: KioskPreferences,
    onUnlocked: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    var enteredPin by remember { mutableStateOf("") }
    var pinErr by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Enter Kiosk Admin PIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = enteredPin,
                    onValueChange = { enteredPin = it.filter(Char::isDigit).take(8); pinErr = null },
                    label = { Text("Admin PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        autoCorrectEnabled = false,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                pinErr?.let { msg -> Text(msg, style = WcType.bodySm, color = t.alert) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when (val res = kioskPrefs.verifyAdminPinResult(enteredPin)) {
                    KioskPreferences.PinVerifyResult.Success -> onUnlocked()
                    is KioskPreferences.PinVerifyResult.Wrong -> {
                        pinErr = if (res.attemptsRemainingBeforeLockout > 0) {
                            "Incorrect Admin PIN (${res.attemptsRemainingBeforeLockout} attempts left)"
                        } else "Incorrect Admin PIN"
                        enteredPin = ""
                    }
                    is KioskPreferences.PinVerifyResult.Locked -> {
                        pinErr = "Too many attempts · try again in ${res.remainingSeconds}s"
                        enteredPin = ""
                    }
                }
            }) { Text("Unlock") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

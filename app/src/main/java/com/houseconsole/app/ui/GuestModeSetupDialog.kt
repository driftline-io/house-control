package com.houseconsole.app.ui

import android.content.Context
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.util.Base64
import com.houseconsole.app.core.Secrets
import com.houseconsole.app.ha.Entity
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuestModeSetupDialog(
    initial: GuestModeState,
    summaries: List<AreaSummary>,
    onSave: (GuestModeState, String?) -> Unit,
    onOpenWelcomePack: (() -> Unit)? = null,
    entities: Map<String, Entity> = emptyMap(),
    areaOf: Map<String, String> = emptyMap(),
    homeName: String = "",
    haUrl: String = "",
    haAccounts: List<com.houseconsole.app.ha.HaSocket.HaAccount> = emptyList(),
    onCreateGuestPass: ((com.houseconsole.app.core.UserAccessPolicy) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var pin by remember { mutableStateOf("") }
    var ssid by remember { mutableStateOf(initial.wifiSsid) }
    var pass by remember { mutableStateOf(initial.wifiPassword) }
    var note by remember { mutableStateOf(initial.welcomeNote) }
    var allowed by remember { mutableStateOf(initial.allowedAreaIds) }
    val pinReady = GuestPinSecurity.isValidNewPin(pin) || (pin.isEmpty() && initial.hasPin)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(20.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Person, null, tint = t.accent, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Guest / Babysitter Mode", style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(16.dp)) }
                }
                Spacer(Modifier.height(12.dp))
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it.filter(Char::isDigit).take(GuestPinSecurity.MAX_PIN_LEN) },
                        label = { Text(if (initial.hasPin) "Change Exit PIN (4–8 digits, leave blank to keep)" else "Set Exit PIN (required, 4–8 digits)") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                            autoCorrectEnabled = false,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!pinReady) {
                        Text("Choose a 4–8 digit PIN before starting Guest Mode.", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.alert)
                    }
                    OutlinedTextField(value = ssid, onValueChange = { ssid = it.take(64) }, label = { Text("Guest Wi-Fi Name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it.take(64) },
                        label = { Text("Guest Wi-Fi Password (optional)") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                            autoCorrectEnabled = false,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(value = note, onValueChange = { note = it.take(180) }, label = { Text("Welcome message") }, maxLines = 2, modifier = Modifier.fillMaxWidth())
                    Text("ALLOWED ROOMS (BLANK = COMMON AREAS)", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
                    val lightAreas = summaries.filter { it.lights > 0 }
                    if (lightAreas.isEmpty()) {
                        Text("No rooms with lights found in Home Assistant.", style = WcType.bodySm, color = t.inkMuted)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            lightAreas.forEach { s ->
                                val sel = s.area.id in allowed
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (sel) t.accent else t.sunken)
                                        .clickable { allowed = if (sel) allowed - s.area.id else allowed + s.area.id }
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                ) { Text(s.area.name, style = WcType.bodySm.copy(fontSize = 12.sp), color = if (sel) Color.White else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                        }
                    }
                    if (onOpenWelcomePack != null) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(t.accent.copy(alpha = 0.10f))
                                .border(1.dp, t.accent.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                                .clickable {
                                    onClose()
                                    onOpenWelcomePack()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Person, null, tint = t.accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text("House Manual, Wi-Fi QR & Checkout Stay →", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent)
                                Text("Wi-Fi SSID/password synced with Guest Welcome Pack", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(t.sunken)
                                .clickable(enabled = pin.isEmpty() || GuestPinSecurity.isValidNewPin(pin)) {
                                    onSave(
                                        GuestModeState(active = false, hasPin = initial.hasPin || GuestPinSecurity.isValidNewPin(pin), wifiSsid = ssid, wifiPassword = pass, welcomeNote = note, allowedAreaIds = allowed),
                                        pin.takeIf { it.isNotEmpty() },
                                    )
                                    onClose()
                                }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text("Save Only", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (pinReady) t.accent else t.sunken)
                                .clickable(enabled = pinReady) {
                                    onSave(
                                        GuestModeState(active = true, hasPin = true, wifiSsid = ssid, wifiPassword = pass, welcomeNote = note, allowedAreaIds = allowed),
                                        pin.takeIf { it.isNotEmpty() },
                                    )
                                    onClose()
                                }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text("Start Guest", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (pinReady) Color.White else t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    if (onCreateGuestPass != null) {
                        Spacer(Modifier.height(10.dp))
                        var showPassCreator by remember { mutableStateOf(false) }
                        var passName by remember { mutableStateOf("Weekend Guest") }
                        var selectedUserId by remember { mutableStateOf("") }
                        var passHours by remember { mutableStateOf(24) }
                        var allowPassLights by remember { mutableStateOf(true) }
                        var allowPassClimate by remember { mutableStateOf(true) }
                        var allowPassCovers by remember { mutableStateOf(false) }
                        var savedPassStatus by remember { mutableStateOf<String?>(null) }

                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(t.sunken)
                                .clickable { showPassCreator = !showPassCreator }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Lock, null, tint = t.accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Create Temporary Guest Pass", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text("Auto-expiring access (blocks locks, alarms & cameras)", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                            }
                            Text(if (showPassCreator) "Hide" else "Create", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.accent)
                        }

                        if (showPassCreator) {
                            Spacer(Modifier.height(8.dp))
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(t.sunken)
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val activeAccounts = remember(haAccounts) { haAccounts.filter { it.isActive } }
                                if (activeAccounts.isNotEmpty()) {
                                    Text("Link to Home Assistant account (optional)", style = WcType.label, color = t.inkMuted)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        activeAccounts.forEach { acc ->
                                            val sel = selectedUserId == acc.id
                                            Box(
                                                Modifier
                                                    .clip(RoundedCornerShape(50))
                                                    .background(if (sel) t.accent else t.surface)
                                                    .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                                    .clickable {
                                                        if (sel) {
                                                            selectedUserId = ""
                                                        } else {
                                                            selectedUserId = acc.id
                                                            passName = acc.name
                                                        }
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                            ) { Text(acc.name, style = WcType.label, color = if (sel) Color.White else t.ink) }
                                        }
                                    }
                                }
                                OutlinedTextField(
                                    value = passName,
                                    onValueChange = {
                                        passName = it
                                        if (selectedUserId.isNotEmpty() && activeAccounts.none { acc -> acc.id == selectedUserId && acc.name.equals(it.trim(), ignoreCase = true) }) {
                                            selectedUserId = ""
                                        }
                                    },
                                    label = { Text("Guest label (matches HA guest account)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(12 to "12h", 24 to "24h", 48 to "48h", 168 to "7 days").forEach { (h, lbl) ->
                                        val sel = passHours == h
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(if (sel) t.accent else t.surface)
                                                .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                                .clickable { passHours = h }
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                        ) { Text(lbl, style = WcType.label, color = if (sel) Color.White else t.ink) }
                                    }
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(
                                        Triple("Lights", allowPassLights) { allowPassLights = !allowPassLights },
                                        Triple("Climate", allowPassClimate) { allowPassClimate = !allowPassClimate },
                                        Triple("Blinds", allowPassCovers) { allowPassCovers = !allowPassCovers },
                                    ).forEach { (lbl, sel, onTap) ->
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(if (sel) Color(0xFF119B67).copy(alpha = 0.16f) else t.surface)
                                                .border(1.dp, if (sel) Color(0xFF119B67) else t.border, RoundedCornerShape(50))
                                                .clickable(onClick = onTap)
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                        ) { Text(lbl, style = WcType.label, color = if (sel) Color(0xFF119B67) else t.inkMuted) }
                                    }
                                }
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(t.accent)
                                        .clickable {
                                            val policy = com.houseconsole.app.core.GuestPassEngine.createScopedGuestPolicy(
                                                userId = selectedUserId,
                                                displayName = passName.trim(),
                                                allowedAreaIds = allowed.toList(),
                                                entities = entities,
                                                areaOf = areaOf,
                                                allowLights = allowPassLights,
                                                allowClimate = allowPassClimate,
                                                allowCovers = allowPassCovers,
                                                durationHours = passHours,
                                            )
                                            onCreateGuestPass(policy)
                                            savedPassStatus = "Saved '${policy.displayName}' policy for ${passHours}h (blocks locks, alarms & cameras). Assign this guest label to their Home Assistant account, or invite them via Family -> Invite to Home."
                                        }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) { Text("Generate Scoped Guest Pass", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.onAccent) }
                                savedPassStatus?.let { statusMsg ->
                                    Text(statusMsg, style = WcType.label, color = Color(0xFF119B67))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

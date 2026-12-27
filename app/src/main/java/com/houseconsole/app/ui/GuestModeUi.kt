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

data class GuestModeState(
    val active: Boolean = false,
    val hasPin: Boolean = false,
    val wifiSsid: String = "",
    val wifiPassword: String = "",
    val welcomeNote: String = "Welcome! Tap any room below to control lights and comfort.",
    val allowedAreaIds: Set<String> = emptySet(),
)

sealed interface GuestPinResult {
    data object Success : GuestPinResult
    data class Wrong(val attemptsRemainingBeforeLockout: Int) : GuestPinResult
    data class Locked(val remainingSeconds: Long) : GuestPinResult
}

/** Pure salted PBKDF2-HMAC-SHA256 PIN hashing (with legacy SHA-256 verification) & exponential lockout helper. */
object GuestPinSecurity {
    const val MIN_PIN_LEN = 4
    const val MAX_PIN_LEN = 8
    const val LOCKOUT_THRESHOLD = 5
    const val BASE_LOCKOUT_MS = 30_000L
    const val MAX_LOCKOUT_MS = 300_000L
    const val PBKDF2_ITERATIONS = 210_000
    const val PBKDF2_KEY_BITS = 256
    const val ALGO_PBKDF2 = "pbkdf2_sha256_210k"

    fun isValidNewPin(pin: String): Boolean = pin.length in MIN_PIN_LEN..MAX_PIN_LEN && pin.all(Char::isDigit)

    fun generateSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    fun hashPinBytes(pin: String, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, PBKDF2_KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    internal fun legacySha256Bytes(pin: String, salt: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt)
        md.update(pin.toByteArray(Charsets.UTF_8))
        return md.digest()
    }

    fun verifyHashBytes(candidate: String, salt: ByteArray, expectedHash: ByteArray): Boolean {
        val actual = hashPinBytes(candidate, salt)
        return MessageDigest.isEqual(actual, expectedHash)
    }

    fun verifyLegacySha256Bytes(candidate: String, salt: ByteArray, expectedHash: ByteArray): Boolean {
        val actual = legacySha256Bytes(candidate, salt)
        return MessageDigest.isEqual(actual, expectedHash)
    }

    /** Exponential backoff starting at 30s on failure #5, doubling up to 5 minutes. */
    fun lockoutDurationMs(failedAttempts: Int): Long {
        if (failedAttempts < LOCKOUT_THRESHOLD) return 0L
        val shift = (failedAttempts - LOCKOUT_THRESHOLD).coerceAtMost(4)
        return (BASE_LOCKOUT_MS shl shift).coerceAtMost(MAX_LOCKOUT_MS)
    }
}

/** Lightweight reader for widgets/tiles/services checking whether Guest Mode is active without touching Keystore. */
object GuestModePrefs {
    fun load(context: Context): GuestModeState {
        val prefs = context.applicationContext.getSharedPreferences("guest_mode", Context.MODE_PRIVATE)
        return GuestModeState(
            active = prefs.getBoolean("active", false),
            allowedAreaIds = prefs.getStringSet("allowedAreas", null)
                ?: prefs.getStringSet("allowed_areas", emptySet()).orEmpty().toSet(),
        )
    }
}

class GuestModeStore(context: Context, secrets: Secrets? = null) {
    private val appCtx = context.applicationContext
    private val secretStore = secrets ?: Secrets(appCtx)
    private val prefs = appCtx.getSharedPreferences("guest_mode", Context.MODE_PRIVATE)

    init {
        migrateLegacyPlaintext()
    }

    private fun migrateLegacyPlaintext() {
        val legacyPin = prefs.getString("pin", null)?.trim()
        if (legacyPin != null) {
            if (legacyPin.length in GuestPinSecurity.MIN_PIN_LEN..GuestPinSecurity.MAX_PIN_LEN &&
                legacyPin != "1234" &&
                secretStore.get(KEY_PIN_HASH).isNullOrBlank()
            ) {
                storePinHash(legacyPin)
            }
            prefs.edit().remove("pin").apply()
        }
        val legacyPass = prefs.getString("wifiPassword", null)
        if (legacyPass != null) {
            if (legacyPass.isNotBlank() && secretStore.get(KEY_WIFI_PASS).isNullOrBlank()) {
                secretStore.put(KEY_WIFI_PASS, legacyPass)
            }
            prefs.edit().remove("wifiPassword").apply()
        }
    }

    private fun storePinHash(pin: String) {
        val salt = GuestPinSecurity.generateSalt()
        val hash = GuestPinSecurity.hashPinBytes(pin, salt)
        secretStore.put(KEY_PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
        secretStore.put(KEY_PIN_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
        prefs.edit().putString(KEY_PIN_ALGO, GuestPinSecurity.ALGO_PBKDF2).apply()
    }

    fun hasPinConfigured(): Boolean = !secretStore.get(KEY_PIN_HASH).isNullOrBlank()

    fun load(): GuestModeState {
        val hasPin = hasPinConfigured()
        val active = prefs.getBoolean("active", false) && hasPin
        return GuestModeState(
            active = active,
            hasPin = hasPin,
            wifiSsid = prefs.getString("wifiSsid", "") ?: "",
            wifiPassword = secretStore.get(KEY_WIFI_PASS).orEmpty(),
            welcomeNote = prefs.getString("welcomeNote", "Welcome! Tap any room below to control lights and comfort.") ?: "",
            allowedAreaIds = prefs.getStringSet("allowedAreas", emptySet()).orEmpty(),
        )
    }

    fun save(s: GuestModeState, newPin: String? = null): GuestModeState {
        val cleanPin = newPin?.trim().orEmpty()
        if (cleanPin.isNotEmpty() && GuestPinSecurity.isValidNewPin(cleanPin)) {
            storePinHash(cleanPin)
            resetLockout()
        }
        val hasPin = hasPinConfigured()
        val effectiveActive = s.active && hasPin
        if (s.wifiPassword.isNotBlank()) secretStore.put(KEY_WIFI_PASS, s.wifiPassword)
        else secretStore.delete(KEY_WIFI_PASS)
        prefs.edit()
            .putBoolean("active", effectiveActive)
            .putString("wifiSsid", s.wifiSsid.trim())
            .putString("welcomeNote", s.welcomeNote.trim())
            .putStringSet("allowedAreas", s.allowedAreaIds)
            .remove("pin")
            .remove("wifiPassword")
            .apply()
        return s.copy(active = effectiveActive, hasPin = hasPin)
    }

    fun verifyPin(candidate: String, nowMs: Long = System.currentTimeMillis()): GuestPinResult {
        val lockUntil = prefs.getLong(KEY_LOCKOUT_UNTIL, 0L)
        if (lockUntil > nowMs) {
            return GuestPinResult.Locked(((lockUntil - nowMs) + 999L) / 1000L)
        }
        val hashB64 = secretStore.get(KEY_PIN_HASH) ?: return GuestPinResult.Wrong(0)
        val saltB64 = secretStore.get(KEY_PIN_SALT) ?: return GuestPinResult.Wrong(0)
        val expected = runCatching { Base64.decode(hashB64, Base64.NO_WRAP) }.getOrNull() ?: return GuestPinResult.Wrong(0)
        val salt = runCatching { Base64.decode(saltB64, Base64.NO_WRAP) }.getOrNull() ?: return GuestPinResult.Wrong(0)
        val clean = candidate.trim()
        val isPbkdf2 = prefs.getString(KEY_PIN_ALGO, null) == GuestPinSecurity.ALGO_PBKDF2
        val matched = if (isPbkdf2) {
            GuestPinSecurity.verifyHashBytes(clean, salt, expected)
        } else {
            val ok = GuestPinSecurity.verifyLegacySha256Bytes(clean, salt, expected)
            if (ok) storePinHash(clean) // Transparently upgrade legacy SHA-256 PIN to PBKDF2
            ok
        }
        if (matched) {
            resetLockout()
            return GuestPinResult.Success
        }
        val fails = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
        val lockMs = GuestPinSecurity.lockoutDurationMs(fails)
        val editor = prefs.edit().putInt(KEY_FAILED_ATTEMPTS, fails)
        if (lockMs > 0L) {
            editor.putLong(KEY_LOCKOUT_UNTIL, nowMs + lockMs).apply()
            return GuestPinResult.Locked((lockMs + 999L) / 1000L)
        }
        editor.apply()
        return GuestPinResult.Wrong((GuestPinSecurity.LOCKOUT_THRESHOLD - fails).coerceAtLeast(0))
    }

    private fun resetLockout() {
        prefs.edit().remove(KEY_FAILED_ATTEMPTS).remove(KEY_LOCKOUT_UNTIL).apply()
    }

    /** Wipes Guest Mode settings and encrypted PIN/Wi-Fi password on sign-out. */
    fun clear() {
        secretStore.delete(KEY_PIN_HASH)
        secretStore.delete(KEY_PIN_SALT)
        secretStore.delete(KEY_WIFI_PASS)
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_PIN_HASH = "guest-pin-hash"
        private const val KEY_PIN_SALT = "guest-pin-salt"
        private const val KEY_PIN_ALGO = "pin_algo"
        private const val KEY_WIFI_PASS = "guest-wifi-password"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_LOCKOUT_UNTIL = "lockout_until_ms"
    }
}

private val GUEST_CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())

/**
 * Full-screen simplified Guest / Babysitter Console for the Wall Tablet:
 *  - Shows welcome message, clock, weather, Guest Wi-Fi details, common-area lights & climates
 *  - Hides cameras, alarm disarm, locks, master bedroom, energy tariffs, and settings behind PIN
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuestModeOverlay(
    state: GuestModeState,
    homeName: String,
    weatherTemp: String,
    summaries: List<AreaSummary>,
    entities: Map<String, Entity>,
    areaOf: Map<String, String> = emptyMap(),
    onVerifyPin: (String) -> GuestPinResult,
    onToggleAreaLights: (AreaSummary) -> Unit,
    onClimateToggle: (Entity) -> Unit,
    onExitGuestMode: () -> Unit,
    onOpenWelcomePack: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val now = Instant.ofEpochMilli(clockMinute()).atZone(LocalHomeZone.current)
    var showPinDialog by remember { mutableStateOf(false) }
    var showWifiPass by remember { mutableStateOf(false) }

    val visibleAreas = remember(summaries, state.allowedAreaIds) {
        val base = summaries.filter { it.lights > 0 }
        if (state.allowedAreaIds.isNotEmpty()) base.filter { it.area.id in state.allowedAreaIds }
        else base.filterNot { "master" in it.area.name.lowercase() || "bedroom" in it.area.name.lowercase() }.ifEmpty { base.take(6) }
    }
    val visibleClimates = remember(entities, state.allowedAreaIds, areaOf) {
        val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
        entities.values.filter { c ->
            c.domain == "climate" && c.available &&
                !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, c.id) &&
                c.id != cfg.entities.poolHeater &&
                "master" !in c.name.lowercase() &&
                (state.allowedAreaIds.isEmpty() || areaOf[c.id] in state.allowedAreaIds)
        }.take(4)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(t.canvas)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        "GUEST MODE · ${homeName.uppercase()}",
                        style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.6.sp),
                        color = t.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    val clockLine = listOfNotNull(
                        GUEST_CLOCK.format(now),
                        weatherTemp.takeIf { it.isNotBlank() && it != "—" },
                    ).joinToString(" · ")
                    Text(
                        clockLine,
                        style = WcType.headlineMd.copy(fontWeight = FontWeight.Light),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onOpenWelcomePack != null) {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.accent.copy(alpha = 0.16f))
                                .border(1.dp, t.accent.copy(alpha = 0.45f), RoundedCornerShape(50))
                                .clickable { onOpenWelcomePack() }
                                .padding(horizontal = 13.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon("qrcode", t.accent, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("House Guide & Wi-Fi QR", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
                        }
                    }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.surface)
                            .border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable { showPinDialog = true }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Lock, null, tint = t.inkMuted, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Exit Guest", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false)
                    }
                }
            }

            if (state.welcomeNote.isNotBlank()) {
                WcCard(padding = 18.dp, enter = false) {
                    Text(state.welcomeNote, style = WcType.body.copy(fontSize = 16.sp), color = t.ink)
                }
            }

            if (state.wifiSsid.isNotBlank()) {
                WcCard(padding = 18.dp, enter = false) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(t.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Wifi, null, tint = t.accent, modifier = Modifier.size(22.dp)) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("GUEST WI-FI", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
                            Text("Network: ${state.wifiSsid}", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            if (state.wifiPassword.isNotBlank()) {
                                Text(
                                    "Password: ${if (showWifiPass) state.wifiPassword else "••••••••"}",
                                    style = WcType.bodySm,
                                    color = t.inkMuted,
                                )
                            }
                        }
                        if (state.wifiPassword.isNotBlank()) {
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).background(t.sunken).clickable { showWifiPass = !showWifiPass },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    if (showWifiPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    "Show password",
                                    tint = t.ink,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (visibleAreas.isNotEmpty()) {
                Text("LIGHTS", style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    visibleAreas.forEach { s ->
                        val on = s.lightsOn > 0
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (on) WcTokens.Amber.copy(alpha = 0.16f) else t.surface)
                                .border(1.dp, if (on) WcTokens.Amber.copy(alpha = 0.45f) else t.border, RoundedCornerShape(16.dp))
                                .clickable { onToggleAreaLights(s) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Lightbulb, null, tint = if (on) WcTokens.Amber else t.inkMuted, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(9.dp))
                            Column {
                                Text(s.area.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (on) "${s.lightsOn} on" else "Off", style = WcType.label.copy(fontSize = 10.5.sp), color = if (on) WcTokens.Amber else t.inkDim, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }

            if (visibleClimates.isNotEmpty()) {
                Text("CLIMATE", style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    visibleClimates.forEach { c ->
                        val on = c.state != "off"
                        val cur = c.double("current_temperature")?.let { "${Math.round(it)}°" } ?: "—"
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (on) t.accent.copy(alpha = 0.16f) else t.surface)
                                .border(1.dp, if (on) t.accent.copy(alpha = 0.45f) else t.border, RoundedCornerShape(16.dp))
                                .clickable { onClimateToggle(c) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Thermostat, null, tint = if (on) t.accent else t.inkMuted, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(9.dp))
                            Column {
                                Text(c.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("$cur · ${if (on) c.state.replaceFirstChar(Char::uppercase) else "Off"}", style = WcType.label.copy(fontSize = 10.5.sp), color = if (on) t.accent else t.inkDim)
                            }
                        }
                    }
                }
            }
            if (visibleAreas.isEmpty() && visibleClimates.isEmpty()) {
                WcCard(padding = 20.dp, enter = false) {
                    Text(
                        "No guest rooms or climate controls have been shared yet. Ask the host to enable rooms in Guest Mode settings.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                }
            }
        }
    }

    if (showPinDialog) {
        var entered by remember { mutableStateOf("") }
        var pinError by remember { mutableStateOf<String?>(null) }
        fun submitPin() {
            if (entered.length < GuestPinSecurity.MIN_PIN_LEN) {
                pinError = "Enter at least ${GuestPinSecurity.MIN_PIN_LEN} digits"
                return
            }
            when (val res = onVerifyPin(entered)) {
                GuestPinResult.Success -> {
                    entered = ""
                    pinError = null
                    showPinDialog = false
                    onExitGuestMode()
                }
                is GuestPinResult.Wrong -> {
                    entered = ""
                    pinError = if (res.attemptsRemainingBeforeLockout > 0) {
                        "Incorrect PIN (${res.attemptsRemainingBeforeLockout} tries left)"
                    } else {
                        "Incorrect PIN"
                    }
                }
                is GuestPinResult.Locked -> {
                    entered = ""
                    pinError = "Too many attempts. Try again in ${res.remainingSeconds}s"
                }
            }
        }
        Dialog(onDismissRequest = { showPinDialog = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable { showPinDialog = false }.padding(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .widthIn(max = 360.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(t.surface)
                        .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Enter PIN to Exit Guest Mode", style = WcType.headlineSm, color = t.ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (entered.isEmpty()) "••••" else "•".repeat(entered.length),
                        style = WcType.headlineMd.copy(letterSpacing = 6.sp),
                        color = if (pinError != null) t.alert else t.ink,
                    )
                    if (pinError != null) {
                        Spacer(Modifier.height(4.dp))
                        Text(pinError!!, style = WcType.bodySm, color = t.alert)
                    }
                    Spacer(Modifier.height(12.dp))
                    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("C", "0", "⌫"))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        rows.forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { key ->
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .height(46.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(t.sunken)
                                            .clickable {
                                                pinError = null
                                                when (key) {
                                                    "C" -> entered = ""
                                                    "⌫" -> if (entered.isNotEmpty()) entered = entered.dropLast(1)
                                                    else -> if (entered.length < GuestPinSecurity.MAX_PIN_LEN) entered += key
                                                }
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (key == "⌫") Icon(Icons.Filled.Backspace, "Back", tint = t.ink, modifier = Modifier.size(18.dp))
                                        else Text(key, style = WcType.body.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (entered.length >= GuestPinSecurity.MIN_PIN_LEN) t.accent else t.sunken)
                            .clickable(enabled = entered.length >= GuestPinSecurity.MIN_PIN_LEN) { submitPin() }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Unlock",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = if (entered.length >= GuestPinSecurity.MIN_PIN_LEN) Color.White else t.inkDim,
                        )
                    }
                }
            }
        }
    }
}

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
    onCreateGuestPass: ((com.houseconsole.app.core.UserAccessPolicy, String) -> Unit)? = null,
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
                        var passHours by remember { mutableStateOf(24) }
                        var allowPassLights by remember { mutableStateOf(true) }
                        var allowPassClimate by remember { mutableStateOf(true) }
                        var allowPassCovers by remember { mutableStateOf(false) }
                        var mintedPassQr by remember { mutableStateOf<String?>(null) }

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
                                OutlinedTextField(
                                    value = passName,
                                    onValueChange = { passName = it },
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
                                                userId = "",
                                                displayName = passName.trim(),
                                                allowedAreaIds = allowed.toList(),
                                                entities = entities,
                                                areaOf = areaOf,
                                                allowLights = allowPassLights,
                                                allowClimate = allowPassClimate,
                                                allowCovers = allowPassCovers,
                                                durationHours = passHours,
                                            )
                                            val generatedPin = pin.trim().takeIf { GuestPinSecurity.isValidNewPin(it) }
                                                ?: "%06d".format(java.security.SecureRandom().nextInt(1_000_000))
                                            val qr = com.houseconsole.app.core.GuestPassEngine.buildPassQrPayload(
                                                homeName = homeName.ifBlank { "Home" },
                                                haUrl = haUrl,
                                                policy = policy,
                                                pin = generatedPin,
                                            )
                                            mintedPassQr = qr
                                            onCreateGuestPass(policy, qr)
                                        }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) { Text("Generate Scoped Guest Pass", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White) }
                                mintedPassQr?.let { qrRaw ->
                                    Text("Pass saved & active (${passHours}h). Limits this app only (uses your HA connection — share only with trusted guests):", style = WcType.label, color = Color(0xFF119B67))
                                    Text(qrRaw, style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

package com.houseconsole.app.doorbell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.LifeEventModesEngine
import com.houseconsole.app.core.Secrets
import com.houseconsole.app.house
import com.houseconsole.app.ui.GuestModePrefs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.ZonedDateTime
import java.util.Base64
import androidx.core.content.edit

/**
 * Dependency-free UnifiedPush Android connector specification constants and pure validation helpers.
 * Works with `ntfy` and any UnifiedPush distributor with zero Firebase keys or idle battery drain.
 */
object UnifiedPushContract {
    const val ACTION_REGISTER = "org.unifiedpush.android.distributor.REGISTER"
    const val ACTION_UNREGISTER = "org.unifiedpush.android.distributor.UNREGISTER"
    const val ACTION_MESSAGE_ACK = "org.unifiedpush.android.distributor.MESSAGE_ACK"

    const val ACTION_NEW_ENDPOINT = "org.unifiedpush.android.connector.NEW_ENDPOINT"
    const val ACTION_MESSAGE = "org.unifiedpush.android.connector.MESSAGE"
    const val ACTION_REGISTRATION_FAILED = "org.unifiedpush.android.connector.REGISTRATION_FAILED"
    const val ACTION_UNREGISTERED = "org.unifiedpush.android.connector.UNREGISTERED"

    const val EXTRA_TOKEN = "token"
    const val EXTRA_ENDPOINT = "endpoint"
    const val EXTRA_MESSAGE = "message"
    const val EXTRA_BYTES_MESSAGE = "bytesMessage"
    const val EXTRA_MESSAGE_ID = "id"
    const val EXTRA_REASON = "reason"
    const val EXTRA_MESSAGE_FOR_DISTRIBUTOR = "messageForDistributor"

    const val MAX_ENDPOINT_LEN = 1_000
    const val MAX_PAYLOAD_BYTES = 4_096
    const val EVENT_TYPE_DOORBELL_RING = "doorbell_ring"

    private val json = Json { ignoreUnknownKeys = true }

    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val da = MessageDigest.getInstance("SHA-256").digest(a.toByteArray(Charsets.UTF_8))
        val db = MessageDigest.getInstance("SHA-256").digest(b.toByteArray(Charsets.UTF_8))
        return MessageDigest.isEqual(da, db)
    }

    /** Accepts HTTPS endpoints or local/LAN HTTP endpoints only (max 1000 chars per UnifiedPush spec). */
    fun isValidEndpoint(raw: String, isLocalFn: (String) -> Boolean = Endpoints::isLocalAddress): Boolean {
        val url = raw.trim()
        if (url.isEmpty() || url.length > MAX_ENDPOINT_LEN) return false
        return when {
            url.startsWith("https://", ignoreCase = true) -> url.length > 10
            url.startsWith("http://", ignoreCase = true) -> isLocalFn(url)
            else -> false
        }
    }

    /**
     * Parses and authenticates an incoming UnifiedPush doorbell payload JSON.
     * Supports plaintext `{"type":"doorbell_ring","secret":"..."}` and optional AES-256-GCM E2E
     * encrypted envelopes `{"v":1,"ref":"...","enc":"..."}` when [pushE2eKeyBase64] is configured.
     */
    private val recentPushRefs = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 128
    }

    fun verifyDoorbellPayload(bytes: ByteArray, expectedSecret: String, pushE2eKeyBase64: String? = null): Boolean =
        verifyDoorbellPayload(
            bytes = bytes,
            expectedSecret = expectedSecret,
            validE2eKeys = listOfNotNull(pushE2eKeyBase64?.takeIf { it.isNotBlank() }),
            context = null,
        )

    fun verifyDoorbellPayload(
        bytes: ByteArray,
        expectedSecret: String,
        validE2eKeys: List<String>,
        context: Context? = null,
    ): Boolean = verifyAlertEnvelope(bytes, expectedSecret, validE2eKeys, context) != null

    /**
     * Decrypts, replay-checks, and authenticates any UnifiedPush alert envelope
     * (`doorbell_ring`, `alert_call`, or `alert_cancelled`).
     */
    fun verifyAlertEnvelope(
        bytes: ByteArray,
        expectedSecret: String,
        validE2eKeys: List<String>,
        context: Context? = null,
    ): com.houseconsole.core.ha.CoreAlertCallsAndPairing.UnifiedPushAlertEnvelope? {
        if (expectedSecret.length < 16) return null
        if (bytes.isEmpty() || bytes.size > MAX_PAYLOAD_BYTES) return null
        val rawText = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull()?.trim() ?: return null
        val activeKeys = validE2eKeys.filter { it.isNotBlank() }
        val text = if (activeKeys.isNotEmpty()) {
            // Once E2E push encryption is configured, refuse plaintext downgrades and replay refs.
            var decrypted: Pair<String, String>? = null
            for (k in activeKeys) {
                val attempt = com.houseconsole.core.ha.CoreReliabilityAndRules.PushCrypto.decryptPayload(rawText, k)
                if (attempt != null) {
                    decrypted = attempt
                    break
                }
            }
            val (ref, plain) = decrypted ?: return null
            if (ref.isBlank()) return null
            synchronized(recentPushRefs) {
                if (ref in recentPushRefs) return null
                if (context != null && DoorbellPushPrefs.hasReplayRef(context, ref)) return null
                recentPushRefs[ref] = System.currentTimeMillis()
                if (context != null) DoorbellPushPrefs.recordReplayRef(context, ref)
            }
            plain
        } else rawText
        val obj: JsonObject = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val secret = (obj["secret"] as? JsonPrimitive)?.content.orEmpty()
        if (!constantTimeEquals(secret, expectedSecret)) return null
        return com.houseconsole.core.ha.CoreAlertCallsAndPairing.parseUnifiedPushEnvelope(obj)
    }

    internal fun clearInMemoryReplayRefsForTest() {
        synchronized(recentPushRefs) { recentPushRefs.clear() }
    }

    fun buildHomeAssistantYaml(
        endpointUrl: String,
        payloadSecret: String,
        triggerEntityId: String,
    ): String {
        val trigger = triggerEntityId.ifBlank { "event.front_doorbell_chime" }
        val safeUrl = endpointUrl.ifBlank { "https://ntfy.example.com/YOUR_UNIFIEDPUSH_TOPIC" }
        val safeSecret = payloadSecret.ifBlank { "REPLACE_WITH_SECRET_FROM_APP" }
        return """
            # configuration.yaml
            rest_command:
              house_control_doorbell_push:
                url: "$safeUrl"
                method: POST
                headers:
                  Priority: "max"
                  Content-Type: "application/json"
                payload: '{"type":"doorbell_ring","secret":"$safeSecret"}'

            # automations.yaml
            alias: "Doorbell: Wake Phone (House Control)"
            trigger:
              - platform: state
                entity_id: $trigger
            condition:
              - condition: template
                value_template: "{{ trigger.to_state.state not in ['unknown', 'unavailable', 'off', ''] }}"
            action:
              - service: rest_command.house_control_doorbell_push
            mode: single
        """.trimIndent()
    }
}

/** Device-local storage for UnifiedPush registration state (tokens/secrets stored in [Secrets]). */
object DoorbellPushPrefs {
    private const val PREFS_NAME = "doorbell_unifiedpush"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_DISTRIBUTOR = "distributor_pkg"
    private const val KEY_ENDPOINT = "endpoint_url"
    private const val KEY_LAST_ERROR = "last_error"
    private const val KEY_CAM_ID = "cached_cam_id"
    private const val KEY_CAM_NAME = "cached_cam_name"
    private const val KEY_REPLAY_REFS = "e2e_replay_refs"
    private const val MAX_REPLAY_REFS = 128
    private const val SECRET_UP_TOKEN = "doorbell_up_token"
    private const val SECRET_PAYLOAD = "doorbell_up_payload_secret"

    data class Snapshot(
        val enabled: Boolean,
        val distributorPkg: String,
        val endpointUrl: String,
        val payloadSecret: String,
        val cachedCameraId: String,
        val cachedCameraName: String,
        val lastError: String?,
    ) {
        val isRegistered: Boolean get() = enabled && endpointUrl.isNotBlank() && distributorPkg.isNotBlank()
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(ctx: Context, secrets: Secrets): Snapshot {
        val p = prefs(ctx)
        return Snapshot(
            enabled = p.getBoolean(KEY_ENABLED, false),
            distributorPkg = p.getString(KEY_DISTRIBUTOR, null).orEmpty(),
            endpointUrl = p.getString(KEY_ENDPOINT, null).orEmpty(),
            payloadSecret = secrets.get(SECRET_PAYLOAD).orEmpty(),
            cachedCameraId = p.getString(KEY_CAM_ID, null).orEmpty(),
            cachedCameraName = p.getString(KEY_CAM_NAME, null).orEmpty(),
            lastError = p.getString(KEY_LAST_ERROR, null)?.takeIf { it.isNotBlank() },
        )
    }

    fun registrationToken(secrets: Secrets): String = secrets.get(SECRET_UP_TOKEN).orEmpty()

    fun ensureCredentials(secrets: Secrets): Pair<String, String> {
        val existingTok = secrets.get(SECRET_UP_TOKEN)?.takeIf { it.length >= 16 }
        val existingSec = secrets.get(SECRET_PAYLOAD)?.takeIf { it.length >= 16 }
        val tok = existingTok ?: randomToken().also { secrets.put(SECRET_UP_TOKEN, it) }
        val sec = existingSec ?: randomToken().also { secrets.put(SECRET_PAYLOAD, it) }
        return tok to sec
    }

    fun rotatePayloadSecret(secrets: Secrets): String =
        randomToken().also { secrets.put(SECRET_PAYLOAD, it) }

    fun savePendingRegistration(ctx: Context, distributorPkg: String, cameraId: String, cameraName: String) {
        prefs(ctx).edit {
            putBoolean(KEY_ENABLED, true)
            putString(KEY_DISTRIBUTOR, distributorPkg)
            putString(KEY_CAM_ID, cameraId)
            putString(KEY_CAM_NAME, cameraName)
            remove(KEY_LAST_ERROR)
        }
    }

    fun cacheDoorbellCamera(ctx: Context, cameraId: String, cameraName: String) {
        if (cameraId.isBlank()) return
        prefs(ctx).edit {
            putString(KEY_CAM_ID, cameraId)
            putString(KEY_CAM_NAME, cameraName)
        }
    }

    fun saveEndpoint(ctx: Context, endpoint: String) {
        prefs(ctx).edit {
            putString(KEY_ENDPOINT, endpoint)
            remove(KEY_LAST_ERROR)
        }
    }

    fun saveError(ctx: Context, reason: String) {
        prefs(ctx).edit { putString(KEY_LAST_ERROR, reason) }
    }

    fun hasReplayRef(ctx: Context, ref: String): Boolean {
        if (ref.isBlank()) return true
        val raw = prefs(ctx).getString(KEY_REPLAY_REFS, null).orEmpty()
        if (raw.isEmpty()) return false
        return ref in raw.split(',')
    }

    fun recordReplayRef(ctx: Context, ref: String) {
        if (ref.isBlank() || ',' in ref) return
        val p = prefs(ctx)
        val existing = p.getString(KEY_REPLAY_REFS, null).orEmpty()
            .split(',')
            .filter { it.isNotBlank() && it != ref }
        val next = (existing + ref).takeLast(MAX_REPLAY_REFS)
        p.edit { putString(KEY_REPLAY_REFS, next.joinToString(",")) }
    }

    fun clearRegistration(ctx: Context, secrets: Secrets) {
        prefs(ctx).edit {
            putBoolean(KEY_ENABLED, false)
            remove(KEY_DISTRIBUTOR)
            remove(KEY_ENDPOINT)
            remove(KEY_LAST_ERROR)
        }
        secrets.put(SECRET_UP_TOKEN, "")
    }

    private fun randomToken(): String {
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}

/** Discovers installed UnifiedPush distributors (e.g. `ntfy`) and sends spec-compliant intents. */
object DoorbellPushClient {
    data class Distributor(val packageName: String, val label: String)

    fun discoverDistributors(context: Context): List<Distributor> {
        val pm = context.packageManager
        val probe = Intent(UnifiedPushContract.ACTION_REGISTER)
        val receivers = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryBroadcastReceivers(probe, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryBroadcastReceivers(probe, 0)
        }
        return receivers
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val label = runCatching {
                    ri.loadLabel(pm).toString().ifBlank { pkg }
                }.getOrDefault(pkg)
                Distributor(pkg, label)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun register(context: Context, distributorPkg: String, cameraId: String, cameraName: String) {
        val app = context.applicationContext.house
        val (token, _) = DoorbellPushPrefs.ensureCredentials(app.secrets)
        DoorbellPushPrefs.savePendingRegistration(context, distributorPkg, cameraId, cameraName)
        val intent = Intent(UnifiedPushContract.ACTION_REGISTER).apply {
            `package` = distributorPkg
            putExtra(UnifiedPushContract.EXTRA_TOKEN, token)
            putExtra(UnifiedPushContract.EXTRA_MESSAGE_FOR_DISTRIBUTOR, "House Control Doorbell")
            // Include `application` for older UnifiedPush v1 distributors alongside v2 `token`.
            putExtra("application", context.packageName)
        }
        context.sendBroadcast(intent)
    }

    fun unregister(context: Context) {
        val app = context.applicationContext.house
        val snap = DoorbellPushPrefs.load(context, app.secrets)
        val token = DoorbellPushPrefs.registrationToken(app.secrets)
        if (snap.distributorPkg.isNotBlank() && token.isNotBlank()) {
            val intent = Intent(UnifiedPushContract.ACTION_UNREGISTER).apply {
                `package` = snap.distributorPkg
                putExtra(UnifiedPushContract.EXTRA_TOKEN, token)
            }
            runCatching { context.sendBroadcast(intent) }
        }
        DoorbellPushPrefs.clearRegistration(context, app.secrets)
    }

    fun sendAck(context: Context, distributorPkg: String, token: String, messageId: String) {
        if (distributorPkg.isBlank() || token.isBlank() || messageId.isBlank() || messageId.length > 100) return
        val intent = Intent(UnifiedPushContract.ACTION_MESSAGE_ACK).apply {
            `package` = distributorPkg
            putExtra(UnifiedPushContract.EXTRA_TOKEN, token)
            putExtra(UnifiedPushContract.EXTRA_MESSAGE_ID, messageId)
        }
        runCatching { context.sendBroadcast(intent) }
    }
}

/**
 * Exported UnifiedPush connector receiver.
 * Security invariant: every action requires a constant-time match against the device-local
 * registration token; every `MESSAGE` additionally requires a constant-time match against the
 * device-local `payloadSecret`, and camera IDs come strictly from local config/cache.
 */
class DoorbellPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = runCatching { context.applicationContext.house }.getOrNull() ?: return
        val snap = DoorbellPushPrefs.load(context, app.secrets)
        val expectedToken = DoorbellPushPrefs.registrationToken(app.secrets)
        val token = intent.getStringExtra(UnifiedPushContract.EXTRA_TOKEN).orEmpty()

        if (!snap.enabled || !UnifiedPushContract.constantTimeEquals(token, expectedToken)) {
            return
        }

        when (action) {
            UnifiedPushContract.ACTION_NEW_ENDPOINT -> {
                val endpoint = intent.getStringExtra(UnifiedPushContract.EXTRA_ENDPOINT).orEmpty()
                if (UnifiedPushContract.isValidEndpoint(endpoint)) {
                    DoorbellPushPrefs.saveEndpoint(context, endpoint)
                } else {
                    DoorbellPushPrefs.saveError(context, "Rejected non-HTTPS push endpoint")
                }
            }

            UnifiedPushContract.ACTION_REGISTRATION_FAILED -> {
                val reason = intent.getStringExtra(UnifiedPushContract.EXTRA_REASON).orEmpty().ifBlank { "INTERNAL_ERROR" }
                DoorbellPushPrefs.saveError(context, "Registration failed: $reason")
            }

            UnifiedPushContract.ACTION_UNREGISTERED -> {
                DoorbellPushPrefs.clearRegistration(context, app.secrets)
            }

            UnifiedPushContract.ACTION_MESSAGE -> {
                val msgId = intent.getStringExtra(UnifiedPushContract.EXTRA_MESSAGE_ID).orEmpty()
                if (msgId.isNotEmpty()) {
                    DoorbellPushClient.sendAck(context, snap.distributorPkg, token, msgId)
                }
                val bytes = intent.getByteArrayExtra(UnifiedPushContract.EXTRA_BYTES_MESSAGE)
                    ?: intent.getStringExtra(UnifiedPushContract.EXTRA_MESSAGE)?.toByteArray(Charsets.UTF_8)
                    ?: return
                val validKeys = com.houseconsole.app.core.TofuTlsManager.getValidPushKeys(app.secrets)
                val envelope = UnifiedPushContract.verifyAlertEnvelope(bytes, snap.payloadSecret, validKeys, context = context) ?: return

                if (envelope.type == "alert_cancelled") {
                    if (!envelope.broadcast) {
                        DoorbellCallNotifier.cancelCall(context)
                        if (envelope.state == com.houseconsole.core.ha.CoreAlertCallsAndPairing.AlertCallState.ANSWERED) {
                            val notice = com.houseconsole.core.ha.CoreAlertCallsAndPairing.formatAnsweredElsewhereNotice(
                                envelope.state,
                                envelope.answeredByName,
                            )
                            DoorbellCallNotifier.showAnsweredElsewhereNotice(context, envelope.title, notice)
                        }
                    }
                    return
                }

                if (envelope.callId.isNotBlank() && envelope.trace) {
                    AlertCallLatencyTracer.mark(envelope.callId, "received")
                }

                val cfg = app.config.current
                val entities = app.ha.entities.value
                val guestActive = GuestModePrefs.load(context).active
                val restricted = guestActive || app.ha.isRestrictedOrChildSession()
                if (restricted) return

                val now = ZonedDateTime.now(app.ha.homeZone.value)
                val playSound = DoorbellCallPolicy.shouldRingAudibly(
                    config = cfg,
                    now = now,
                    knockAtNight = app.kioskPrefs.ambient.value.knockAtNight,
                )

                if (envelope.type == "alert_call") {
                    val camId = envelope.cameraId.ifBlank {
                        if (envelope.preset == "doorbell") EntityResolver.doorbellCamera(cfg, entities)?.id ?: snap.cachedCameraId else ""
                    }
                    DoorbellCallNotifier.showIncomingAlertCall(
                        context = context,
                        callId = envelope.callId,
                        preset = envelope.preset,
                        title = envelope.title,
                        body = envelope.body,
                        cameraId = camId,
                        singleScreen = envelope.singleScreen,
                        playSound = playSound,
                        traceEnabled = envelope.trace,
                    )
                    return
                }

                if (!cfg.entities.doorbellPopupEnabled) return
                val isTablet = context.resources.configuration.smallestScreenWidthDp >= 600
                if (!isTablet && !cfg.entities.doorbellPopupOnPhones) return

                val liveCam = EntityResolver.doorbellCamera(cfg, entities)
                val camId = liveCam?.id?.takeIf { it.isNotBlank() } ?: snap.cachedCameraId
                val camName = liveCam?.name?.takeIf { it.isNotBlank() } ?: snap.cachedCameraName.ifBlank { "Doorbell" }
                if (camId.isBlank()) return

                DoorbellCallNotifier.showIncomingCall(
                    context = context,
                    cameraId = camId,
                    cameraName = camName,
                    isTest = false,
                    playSound = playSound,
                )
            }
        }
    }
}

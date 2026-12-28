package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Clean-room pure-Kotlin reliability, media control, weather confidence, comfort profiles,
 * rule-conflict detection, TOFU TLS cert pinning, and AES-256-GCM push crypto engines.
 */
object CoreReliabilityAndRules {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    // -----------------------------------------------------------------------
    // 1.4 Order Outcome Confirmation + Restart-Safe Timed Commands
    // -----------------------------------------------------------------------

    enum class OrderOutcomeStatus { PENDING, CONFIRMED, NO_CONFIRMATION, FAILED }

    @Serializable
    data class TrackedOrder(
        val id: String,
        val entityId: String,
        val domain: String,
        val command: String,
        val expectedStates: Set<String>,
        val isPulse: Boolean,
        val sentAtMs: Long,
        val windowMs: Long,
        val status: OrderOutcomeStatus = OrderOutcomeStatus.PENDING,
        val note: String = "",
        val allowAutoRetry: Boolean = !isPulse,
    )

    class OrderOutcomeTracker {
        private val orders = LinkedHashMap<String, TrackedOrder>()

        fun startTracking(
            id: String,
            entityId: String,
            domain: String,
            command: String,
            currentState: String?,
            isPulse: Boolean = false,
            nowMs: Long = System.currentTimeMillis(),
        ): TrackedOrder {
            val isGateOrCover = domain in setOf("cover", "lock")
            val expected: Set<String> = when {
                domain == "lock" && command.contains("unlock") -> setOf("unlocked")
                domain == "lock" && command.contains("lock") -> setOf("locked")
                domain == "cover" && command.contains("open") -> setOf("open")
                domain == "cover" && command.contains("close") -> setOf("closed")
                isPulse && currentState.equals("closed", true) -> setOf("open", "opening")
                isPulse && currentState.equals("open", true) -> setOf("closed", "closing")
                else -> emptySet()
            }
            val windowMs = when {
                domain == "cover" && currentState.equals("closed", true) && isPulse -> 15_000L
                isGateOrCover -> 60_000L
                else -> 30_000L
            }
            val order = TrackedOrder(id, entityId, domain, command, expected, isPulse, nowMs, windowMs)
            if (expected.isNotEmpty()) orders[id] = order
            return order
        }

        fun onEntityState(entityId: String, state: String, nowMs: Long = System.currentTimeMillis()): List<TrackedOrder> {
            val low = state.lowercase()
            val updated = mutableListOf<TrackedOrder>()
            for ((id, o) in orders.entries.toList()) {
                if (o.entityId == entityId && o.status == OrderOutcomeStatus.PENDING && low in o.expectedStates) {
                    val done = o.copy(status = OrderOutcomeStatus.CONFIRMED, note = "Confirmed ($state)")
                    orders[id] = done
                    updated += done
                }
            }
            return updated
        }

        fun sweepTimeouts(nowMs: Long = System.currentTimeMillis()): List<TrackedOrder> {
            val expired = mutableListOf<TrackedOrder>()
            for ((id, o) in orders.entries.toList()) {
                if (o.status == OrderOutcomeStatus.PENDING && nowMs - o.sentAtMs >= o.windowMs) {
                    val note = "No confirmation — check visually before retrying"
                    val fail = o.copy(status = OrderOutcomeStatus.NO_CONFIRMATION, note = note)
                    orders[id] = fail
                    expired += fail
                }
            }
            return expired
        }

        fun active(): List<TrackedOrder> = orders.values.toList()
        fun dismiss(id: String) { orders.remove(id) }
        fun clear() { orders.clear() }
    }

    @Serializable
    data class TimedCommandEntry(
        val entityId: String,
        val domain: String,
        val actionService: String,
        val revertService: String,
        val durationSec: Int,
        val armedAtMs: Long,
        val expiresAtMs: Long,
        val armedBy: String = "Family",
    )

    data class TimedCommandResult(
        val entries: Map<String, TimedCommandEntry>,
        val shouldDispatchAction: Boolean,
        val dueReverts: List<TimedCommandEntry> = emptyList(),
    )

    object TimedCommandEngine {
        fun armOrExtend(
            current: Map<String, TimedCommandEntry>,
            entityId: String,
            domain: String,
            actionService: String,
            revertService: String,
            durationSec: Int,
            nowMs: Long,
            armedBy: String = "Family",
        ): TimedCommandResult {
            val safeDur = durationSec.coerceIn(10, 86_400)
            val existing = current[entityId]
            val shouldDispatch = existing == null || existing.actionService != actionService
            val next = current.toMutableMap()
            next[entityId] = TimedCommandEntry(entityId, domain, actionService, revertService, safeDur, nowMs, nowMs + safeDur * 1000L, armedBy)
            return TimedCommandResult(next, shouldDispatchAction = shouldDispatch)
        }

        fun onEntityStateRevert(
            current: Map<String, TimedCommandEntry>,
            entityId: String,
            newState: String,
        ): Map<String, TimedCommandEntry> {
            val entry = current[entityId] ?: return current
            val rev = entry.revertService.lowercase()
            val st = newState.lowercase()
            val revertedManually = (rev.contains("off") && st == "off") ||
                (rev.contains("close") && st == "closed") ||
                (rev.contains("lock") && !rev.contains("unlock") && st == "locked")
            return if (revertedManually) current - entityId else current
        }

        fun collectDueReverts(current: Map<String, TimedCommandEntry>, nowMs: Long): TimedCommandResult {
            val due = current.values.filter { it.expiresAtMs <= nowMs }
            val remaining = current.filterValues { it.expiresAtMs > nowMs }
            return TimedCommandResult(remaining, shouldDispatchAction = false, dueReverts = due)
        }
    }

    // -----------------------------------------------------------------------
    // 1.5 Weather Multi-Model & Ensemble Confidence
    // -----------------------------------------------------------------------

    enum class WeatherConfidenceLevel(val label: String) {
        HIGH("High"), MEDIUM("Medium"), LOW("Low"),
    }

    @Serializable
    data class WeatherDayConfidence(
        val dateIso: String,
        val rainProbPct: Int?,
        val tempMaxSpreadC: Double?,
        val p10MaxC: Double?,
        val p50MaxC: Double?,
        val p90MaxC: Double?,
        val modelCount: Int,
        val modelSummary: String,
        val confidence: WeatherConfidenceLevel,
    )

    private fun percentile(sorted: List<Double>, p: Double): Double? {
        if (sorted.isEmpty()) return null
        val idx = (p.coerceIn(0.0, 1.0) * sorted.lastIndex).roundToInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    fun computeEnsembleConfidence(
        dateIso: String,
        deterministicMaxTemps: List<Double>,
        ensembleMaxTemps: List<Double>,
        ensemblePrecipMm: List<Double>,
        highThresholdC: Double = 2.0,
        lowThresholdC: Double = 5.0,
    ): WeatherDayConfidence {
        val detClean = deterministicMaxTemps.filter { it.isFinite() }.sorted()
        val ensClean = ensembleMaxTemps.filter { it.isFinite() }.sorted()
        val precClean = ensemblePrecipMm.filter { it.isFinite() }

        val interModelSpread = if (detClean.size >= 2) detClean.last() - detClean.first() else 0.0
        val p10 = percentile(ensClean, 0.10)
        val p50 = percentile(ensClean, 0.50) ?: percentile(detClean, 0.50)
        val p90 = percentile(ensClean, 0.90)
        val ensSpread = if (p10 != null && p90 != null) p90 - p10 else 0.0
        val spread = if (detClean.size >= 2 || ensClean.size >= 2) max(interModelSpread, ensSpread) else null
        val rainProb = if (precClean.isNotEmpty()) ((precClean.count { it >= 0.5 } * 100.0) / precClean.size).roundToInt() else null
        val level = when {
            spread == null -> WeatherConfidenceLevel.MEDIUM
            spread <= highThresholdC -> WeatherConfidenceLevel.HIGH
            spread <= lowThresholdC -> WeatherConfidenceLevel.MEDIUM
            else -> WeatherConfidenceLevel.LOW
        }
        val summary = buildString {
            if (detClean.isNotEmpty()) append("${detClean.size} models")
            if (ensClean.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append("${ensClean.size} ens")
            }
        }.ifBlank { "Single model" }
        return WeatherDayConfidence(dateIso, rainProb, spread, p10, p50, p90, detClean.size, summary, level)
    }

    fun shouldSoftenAutomation(confidence: WeatherDayConfidence?): Boolean =
        confidence?.confidence == WeatherConfidenceLevel.LOW

    // -----------------------------------------------------------------------
    // 2.1 Single-Flight IR Amp Volume Ramp
    // -----------------------------------------------------------------------

    class IrAmpStepQueue(private val maxPending: Int = 3) {
        private var pending: Int = 0

        @Synchronized
        fun enqueue(dir: Int) {
            if (dir == 0) return
            val s = if (dir > 0) 1 else -1
            if (pending != 0 && (pending > 0) != (s > 0)) pending = 0
            pending = (pending + s).coerceIn(-maxPending, maxPending)
        }

        @Synchronized
        fun takeNextBatch(supportsStepsCount: Boolean): Pair<Int, Int>? {
            if (pending == 0) return null
            val dir = if (pending > 0) 1 else -1
            val count = if (supportsStepsCount) abs(pending) else 1
            pending -= dir * count
            return dir to count
        }

        @Synchronized
        fun letGo() { pending = 0 }

        @Synchronized
        fun pendingCount(): Int = pending

        companion object {
            fun rampDelayMs(stepIndex: Int): Long =
                if (stepIndex <= 0) 450L else (260.0 * 0.85.pow((stepIndex - 1).toDouble())).toLong().coerceAtLeast(90L)
        }
    }

    // -----------------------------------------------------------------------
    // 3.1 ExpectedStates Optimistic Hold & Cover Motion Estimator
    // -----------------------------------------------------------------------

    class ExpectedStatesTracker(
        private val holdMs: Long = 20_000L,
        private val nowFn: () -> Long = System::currentTimeMillis,
    ) {
        private data class Expected(val fields: Map<String, JsonElement>, val untilMs: Long)
        private val heldKeys = setOf("on", "brightness", "color_temp", "color_temp_kelvin", "color", "rgb_color", "hvac_mode", "temperature", "mode")
        private val entries = HashMap<String, Expected>()

        fun expect(entityId: String, fields: Map<String, JsonElement>) {
            val filtered = fields.filterKeys { it in heldKeys }
            if (filtered.isEmpty()) return
            val now = nowFn()
            val prev = entries[entityId]?.takeIf { now < it.untilMs }?.fields.orEmpty()
            entries[entityId] = Expected(prev + filtered, now + holdMs)
        }

        fun forget(entityId: String) { entries.remove(entityId) }

        fun clear() { entries.clear() }

        fun view(entityId: String, reported: Map<String, JsonElement>): Map<String, JsonElement> {
            val e = entries[entityId] ?: return reported
            if (nowFn() >= e.untilMs || e.fields.all { (k, v) -> valuesMatch(reported[k], v) }) {
                entries.remove(entityId)
                return reported
            }
            return reported + e.fields
        }

        private fun valuesMatch(read: JsonElement?, asked: JsonElement): Boolean {
            if (read is kotlinx.serialization.json.JsonArray && asked is kotlinx.serialization.json.JsonArray) {
                return read.size == asked.size && read.indices.all { i -> valuesMatch(read[i], asked[i]) }
            }
            val r = read as? JsonPrimitive ?: return false
            val a = asked as? JsonPrimitive ?: return false
            r.booleanOrNull?.let { return it == a.booleanOrNull }
            val rn = r.doubleOrNull
            val an = a.doubleOrNull
            if (rn != null && an != null) return abs(rn - an) <= max(1.0, abs(an) * 0.02)
            return r.content.equals(a.content, ignoreCase = true)
        }
    }

    data class EstimatedCoverView(val positionPct: Int, val movingDirection: Int, val isEstimated: Boolean)

    class CoverMotionEstimator(
        private val msPerPercent: Long = 250L,
        private val graceMs: Long = 20_000L,
        private val nowFn: () -> Long = System::currentTimeMillis,
    ) {
        private data class Motion(val from: Double, val to: Int, val sinceMs: Long)
        private val motions = HashMap<String, Motion>()

        fun start(entityId: String, currentPct: Int, targetPct: Int) {
            val from = currentPct.coerceIn(0, 100)
            val to = targetPct.coerceIn(0, 100)
            if (from == to) motions.remove(entityId) else motions[entityId] = Motion(from.toDouble(), to, nowFn())
        }

        fun stop(entityId: String) { motions.remove(entityId) }

        fun clear() { motions.clear() }

        fun view(entityId: String, reportedPct: Int, reportedState: String): EstimatedCoverView {
            val m = motions[entityId] ?: return EstimatedCoverView(reportedPct.coerceIn(0, 100), 0, false)
            val now = nowFn()
            val travelMs = (abs(m.to - m.from) * msPerPercent).toLong()
            val low = reportedState.lowercase()
            val movingReported = low == "opening" || low == "closing"
            if (reportedPct == m.to || (!movingReported && now - m.sinceMs > travelMs + graceMs)) {
                motions.remove(entityId)
                return EstimatedCoverView(reportedPct.coerceIn(0, 100), 0, false)
            }
            val done = if (travelMs <= 0L) 1.0 else ((now - m.sinceMs).toDouble() / travelMs).coerceIn(0.0, 1.0)
            val est = m.from + (m.to - m.from) * done
            val up = m.to > m.from
            val pos = if (up) max(est, reportedPct.coerceAtMost(m.to).toDouble()) else kotlin.math.min(est, reportedPct.coerceAtLeast(m.to).toDouble())
            return EstimatedCoverView(pos.roundToInt().coerceIn(0, 100), if (up) 1 else -1, isEstimated = true)
        }
    }

    // -----------------------------------------------------------------------
    // 3.3 Generalized Rule Conflict Detector & Named Comfort Profiles
    // -----------------------------------------------------------------------

    enum class RuleConditionKind { STATE_EQ, MEASURE_ABOVE, MEASURE_BELOW, PRESENCE_HOME, DAYLIGHT, MONTH_RANGE }

    @Serializable
    data class RuleTriggerSpec(val kind: String, val key: String, val days: Set<Int> = emptySet(), val offsetMin: Int = 0)

    @Serializable
    data class RuleConditionSpec(val kind: RuleConditionKind, val key: String = "", val value: String = "", val numA: Double = 0.0, val numB: Double = 0.0)

    @Serializable
    data class RuleActionSpec(val entityId: String, val action: String, val value: String = "")

    @Serializable
    data class AutomationRuleSpec(
        val id: String,
        val name: String,
        val enabled: Boolean = true,
        val triggers: List<RuleTriggerSpec> = emptyList(),
        val conditions: List<RuleConditionSpec> = emptyList(),
        val matchAllConditions: Boolean = true,
        val actions: List<RuleActionSpec> = emptyList(),
    )

    data class RuleConflict(
        val ruleAId: String,
        val ruleBId: String,
        val ruleAName: String,
        val ruleBName: String,
        val entityId: String,
        val detail: String,
    )

    private fun monthsIn(from: Int, to: Int): Set<Int> {
        val f = from.coerceIn(1, 12); val t = to.coerceIn(1, 12)
        return (1..12).filter { if (f <= t) it in f..t else (it >= f || it <= t) }.toSet()
    }

    private fun conditionsExclude(a: RuleConditionSpec, b: RuleConditionSpec): Boolean = when {
        a.kind == RuleConditionKind.DAYLIGHT && b.kind == RuleConditionKind.DAYLIGHT -> a.value != b.value
        a.kind == RuleConditionKind.PRESENCE_HOME && b.kind == RuleConditionKind.PRESENCE_HOME -> a.key == b.key && a.value != b.value
        a.kind == RuleConditionKind.STATE_EQ && b.kind == RuleConditionKind.STATE_EQ -> a.key == b.key && a.value != b.value
        a.kind == RuleConditionKind.MEASURE_ABOVE && b.kind == RuleConditionKind.MEASURE_BELOW && a.key == b.key -> b.numA <= a.numA
        a.kind == RuleConditionKind.MEASURE_BELOW && b.kind == RuleConditionKind.MEASURE_ABOVE && a.key == b.key -> a.numA <= b.numA
        a.kind == RuleConditionKind.MONTH_RANGE && b.kind == RuleConditionKind.MONTH_RANGE ->
            monthsIn(a.numA.toInt(), a.numB.toInt()).intersect(monthsIn(b.numA.toInt(), b.numB.toInt())).isEmpty()
        else -> false
    }

    private fun triggersCoincide(a: RuleTriggerSpec, b: RuleTriggerSpec): Boolean {
        if (a.kind != b.kind || a.key != b.key || a.offsetMin != b.offsetMin) return false
        return a.days.isEmpty() || b.days.isEmpty() || a.days.intersect(b.days).isNotEmpty()
    }

    fun detectRuleConflicts(rules: List<AutomationRuleSpec>): List<RuleConflict> {
        val active = rules.filter { it.enabled }
        val out = mutableListOf<RuleConflict>()
        for (i in active.indices) {
            for (j in i + 1 until active.size) {
                val a = active[i]; val b = active[j]
                if (a.triggers.none { ta -> b.triggers.any { tb -> triggersCoincide(ta, tb) } }) continue
                val reqA = if (a.matchAllConditions || a.conditions.size == 1) a.conditions else emptyList()
                val reqB = if (b.matchAllConditions || b.conditions.size == 1) b.conditions else emptyList()
                if (reqA.any { ca -> reqB.any { cb -> conditionsExclude(ca, cb) } }) continue
                for (aa in a.actions) {
                    val clash = b.actions.firstOrNull { ba ->
                        ba.entityId == aa.entityId && (
                            (aa.action == "turn_on" && ba.action == "turn_off") ||
                                (aa.action == "turn_off" && ba.action == "turn_on") ||
                                (aa.action == ba.action && aa.value != ba.value)
                            )
                    }
                    if (clash != null) {
                        out += RuleConflict(a.id, b.id, a.name, b.name, aa.entityId, "${aa.action}(${aa.value}) vs ${clash.action}(${clash.value})")
                        break
                    }
                }
            }
        }
        return out
    }

    @Serializable
    data class ComfortZoneTarget(val hvacMode: String, val targetTempC: Double, val fanMode: String? = null)

    @Serializable
    data class ComfortProfile(
        val id: String,
        val name: String,
        val colorHex: String,
        val icon: String,
        val targets: Map<String, ComfortZoneTarget> = emptyMap(),
    )

    @Serializable
    data class ComfortScheduleBlock(val dayOfWeek: Int, val startMin: Int, val endMin: Int, val profileId: String)

    fun defaultComfortProfiles(): List<ComfortProfile> = listOf(
        ComfortProfile("home", "Home", "#16A34A", "home"),
        ComfortProfile("eco", "Eco", "#0EA5E9", "leaf"),
        ComfortProfile("night", "Night", "#6366F1", "weather-night"),
        ComfortProfile("away", "Away", "#F59E0B", "shield-home"),
    )

    // -----------------------------------------------------------------------
    // 3.4 TOFU TLS Certificate Pinning & AES-256-GCM Push Crypto
    // -----------------------------------------------------------------------

    @Serializable
    data class TlsCertPin(
        val hostPort: String,
        val sha256Hex: String,
        val subjectCn: String = "",
        val issuerCn: String = "",
        val sans: List<String> = emptyList(),
        val notBeforeMs: Long = 0L,
        val notAfterMs: Long = 0L,
        val pinnedAtMs: Long = 0L,
    )

    enum class TlsPinVerdict { MATCHED, UNPINNED, MISMATCH }

    fun formatSha256Fingerprint(hex: String): String =
        hex.filter { it.isLetterOrDigit() }.uppercase().chunked(2).joinToString(":")

    fun verifyTlsPin(hostPort: String, presentedSha256: String, pins: Map<String, TlsCertPin>): TlsPinVerdict {
        val pin = pins[hostPort.lowercase()] ?: return TlsPinVerdict.UNPINNED
        return if (CoreSecurityUtils.constantTimeEquals(pin.sha256Hex.lowercase(), presentedSha256.lowercase())) {
            TlsPinVerdict.MATCHED
        } else {
            TlsPinVerdict.MISMATCH
        }
    }

    object PushCrypto {
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        fun generateKeyBase64(): String =
            Base64.getEncoder().encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })

        fun encryptPayload(plaintextJson: String, keyBase64: String, ref: String): String {
            val key = Base64.getDecoder().decode(keyBase64.trim())
            require(key.size == 32) { "Push E2E key must be 32 bytes" }
            val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(ref.toByteArray(Charsets.UTF_8))
            val ct = cipher.doFinal(plaintextJson.toByteArray(Charsets.UTF_8))
            val combined = iv + ct
            return buildJsonObject {
                put("v", 1)
                put("ref", ref)
                put("enc", Base64.getEncoder().encodeToString(combined))
            }.toString()
        }

        fun decryptPayload(envelopeJson: String, keyBase64: String): Pair<String, String>? = runCatching {
            val obj = json.parseToJsonElement(envelopeJson) as? JsonObject ?: return null
            if ((obj["v"] as? JsonPrimitive)?.content != "1") return null
            val ref = (obj["ref"] as? JsonPrimitive)?.content ?: return null
            val enc = (obj["enc"] as? JsonPrimitive)?.content ?: return null
            val key = Base64.getDecoder().decode(keyBase64.trim())
            if (key.size != 32) return null
            val raw = Base64.getDecoder().decode(enc)
            if (raw.size <= IV_BYTES + 16) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES))
            cipher.updateAAD(ref.toByteArray(Charsets.UTF_8))
            val plain = cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES).decodeToString()
            ref to plain
        }.getOrNull()
    }
}

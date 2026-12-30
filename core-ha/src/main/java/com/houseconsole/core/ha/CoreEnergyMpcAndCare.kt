package com.houseconsole.core.ha

import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.math.roundToInt

/**
 * Pure cross-platform Wave 4 engines:
 * - Bill-Zero Energy MPC & Snap-Your-Bill local tariff parser
 * - Gentle Pulse Care Circle (Morning Lantern, 2-of-N Break-Glass, GF(256) Shamir 2-of-3 Heirloom)
 * - Peacekeeper room comfort treaties
 * - Living Hearth voice postcards & dinner bell
 * - Zero-Capture Privacy Shield (0.0W Verified cutoff, Silent Duress PIN, Merkle Safety Passport)
 */
object CoreEnergyMpcAndCare {

    object EnergyMpcEngine {
        data class ParsedBillTariff(
            val peakRate: Double? = null,
            val offPeakRate: Double? = null,
            val exportRate: Double? = null,
            val dailySupply: Double? = null,
            val matchedFields: Int = 0,
        )

        data class MpcSlotPlan(
            val slotIndex: Int,
            val recommendedMode: String, // "solar_charge" | "ev_charge" | "peak_discharge" | "hold"
            val gridLimitW: Double,
        )

        data class WeeklyPaybackReceipt(
            val savedAmount: Double,
            val currencySymbol: String,
            val shiftedKwh: Double,
            val solarSelfConsumedPct: Int,
            val daysMeasured: Int,
            val hasEnoughData: Boolean,
        )

        private fun matchRate(text: String, pattern: Regex): Double? =
            pattern.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..5.0 }

        fun parseBillTextToTariff(rawText: String): ParsedBillTariff {
            val peak = matchRate(rawText, Regex("""(?i)peak[^\d$]{0,20}\$?\s*([0-9]+\.[0-9]{2,4})"""))
            val offPeak = matchRate(rawText, Regex("""(?i)off[\s-]?peak[^\d$]{0,20}\$?\s*([0-9]+\.[0-9]{2,4})"""))
            val export = matchRate(rawText, Regex("""(?i)(?:feed[\s-]?in|export|solar\s*credit)[^\d$]{0,20}\$?\s*([0-9]+\.[0-9]{2,4})"""))
            val supply = matchRate(rawText, Regex("""(?i)(?:supply|daily\s*charge|standing)[^\d$]{0,20}\$?\s*([0-9]+\.[0-9]{2,4})"""))
            val count = listOfNotNull(peak, offPeak, export, supply).size
            return ParsedBillTariff(peak, offPeak, export, supply, count)
        }

        fun planSimple48StepMpc(
            tariffBySlot: List<Double>,
            solarKwBySlot: List<Double>,
            fuseLimitW: Double = 12_000.0,
        ): List<MpcSlotPlan> {
            val medianRate = tariffBySlot.sorted().let { if (it.isEmpty()) 0.25 else it[it.size / 2] }
            return (0 until 48).map { slot ->
                val rate = tariffBySlot.getOrElse(slot) { medianRate }
                val solarKw = solarKwBySlot.getOrElse(slot) { 0.0 }
                val mode = when {
                    solarKw >= 1.5 -> "solar_charge"
                    rate >= medianRate * 1.25 -> "peak_discharge"
                    rate <= medianRate * 0.85 -> "ev_charge"
                    else -> "hold"
                }
                MpcSlotPlan(slotIndex = slot, recommendedMode = mode, gridLimitW = fuseLimitW.coerceAtLeast(1_000.0))
            }
        }
    }

    object CareCircleEngine {
        enum class LanternStatus { WAITING, SETTLED, GENTLE_NUDGE, ESCALATED }

        fun evaluateMorningLantern(
            firstActivityMs: Long?,
            expectedByMs: Long,
            nowMs: Long,
            siblingAcksCount: Int = 0,
        ): LanternStatus = when {
            firstActivityMs != null && firstActivityMs > 0L -> LanternStatus.SETTLED
            nowMs <= expectedByMs -> LanternStatus.WAITING
            siblingAcksCount > 0 -> LanternStatus.SETTLED
            nowMs - expectedByMs >= 60 * 60_000L -> LanternStatus.ESCALATED
            else -> LanternStatus.GENTLE_NUDGE
        }

        fun evaluateBreakGlass(approverIds: Set<String>, requiredCount: Int = 2): Boolean {
            val distinctClean = approverIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            return distinctClean.size >= requiredCount.coerceAtLeast(2)
        }
    }

    /** Exact GF(256) (polynomial 0x11B) Shamir 2-of-3 secret sharing for Heirloom Recovery Cards. */
    object ShamirHeirloom2Of3 {
        private const val PREFIX = "hc-heirloom"
        private const val POLY = 0x11B
        private val rng = SecureRandom()

        private fun gfMul(aIn: Int, bIn: Int): Int {
            var a = aIn and 0xFF
            var b = bIn and 0xFF
            var res = 0
            while (b != 0) {
                if ((b and 1) != 0) res = res xor a
                a = a shl 1
                if ((a and 0x100) != 0) a = a xor POLY
                b = b ushr 1
            }
            return res and 0xFF
        }

        private fun gfPow(aIn: Int, expIn: Int): Int {
            var base = aIn and 0xFF
            var exp = expIn
            var res = 1
            while (exp > 0) {
                if ((exp and 1) != 0) res = gfMul(res, base)
                base = gfMul(base, base)
                exp = exp ushr 1
            }
            return res
        }

        private fun gfInv(a: Int): Int {
            require((a and 0xFF) != 0) { "GF(256) inverse of zero" }
            return gfPow(a, 254)
        }

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

        private fun String.fromHex(): ByteArray? {
            if (length % 2 != 0 || isEmpty()) return null
            return runCatching {
                ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            }.getOrNull()
        }

        fun split2Of3(secretUtf8: String): List<String> {
            val secretBytes = secretUtf8.toByteArray(Charsets.UTF_8)
            require(secretBytes.isNotEmpty()) { "Secret cannot be empty" }
            val slopes = ByteArray(secretBytes.size).also { rng.nextBytes(it) }
            return (1..3).map { x ->
                val y = ByteArray(secretBytes.size) { i ->
                    val s = secretBytes[i].toInt() and 0xFF
                    val a1 = slopes[i].toInt() and 0xFF
                    (s xor gfMul(a1, x)).toByte()
                }
                "$PREFIX:$x:${y.toHex()}"
            }
        }

        fun reconstructFromAny2(shareA: String, shareB: String): String? {
            val pa = shareA.trim().split(":")
            val pb = shareB.trim().split(":")
            if (pa.size != 3 || pb.size != 3) return null
            if (pa[0] != PREFIX || pb[0] != PREFIX) return null
            val x1 = pa[1].toIntOrNull() ?: return null
            val x2 = pb[1].toIntOrNull() ?: return null
            if (x1 !in 1..3 || x2 !in 1..3 || x1 == x2) return null
            val y1 = pa[2].fromHex() ?: return null
            val y2 = pb[2].fromHex() ?: return null
            if (y1.size != y2.size) return null

            val denom = gfInv(x1 xor x2)
            // Lagrange basis at x = 0: l1 = x2 / (x1 ^ x2), l2 = x1 / (x1 ^ x2)
            val l1 = gfMul(x2, denom)
            val l2 = gfMul(x1, denom)
            val secret = ByteArray(y1.size) { i ->
                (gfMul(l1, y1[i].toInt() and 0xFF) xor gfMul(l2, y2[i].toInt() and 0xFF)).toByte()
            }
            return String(secret, Charsets.UTF_8)
        }
    }

    object PeacekeeperEngine {
        data class MemberComfortPref(val memberName: String, val preferredC: Double)
        data class RoomTreaty(val targetC: Double, val bandLowC: Double, val bandHighC: Double, val summary: String)

        fun computeRoomTreaty(
            prefs: List<MemberComfortPref>,
            minC: Double = 17.0,
            maxC: Double = 26.0,
        ): RoomTreaty? {
            val valid = prefs.filter { it.preferredC.isFinite() }
            if (valid.isEmpty()) return null
            val avg = valid.map { it.preferredC.coerceIn(minC, maxC) }.average()
            val target = (avg * 2.0).roundToInt() / 2.0
            val lo = (target - 1.0).coerceAtLeast(minC)
            val hi = (target + 1.0).coerceAtMost(maxC)
            val names = valid.joinToString(" & ") { it.memberName.trim().ifBlank { "Member" } }
            return RoomTreaty(target, lo, hi, "Shared target ${"%.1f".format(target)}°C for $names")
        }
    }

    object LivingHearthEngine {
        data class VoicePostcard(
            val id: String,
            val sender: String,
            val message: String,
            val createdAtMs: Long,
            val heard: Boolean = false,
        )

        data class DinnerBellPlan(
            val diningLightIds: List<String>,
            val speakerIds: List<String>,
            val announcement: String,
        )

        fun buildDinnerBellPlan(diningLightIds: List<String>, speakerIds: List<String>): DinnerBellPlan =
            DinnerBellPlan(
                diningLightIds = diningLightIds.distinct(),
                speakerIds = speakerIds.distinct(),
                announcement = "Dinner is ready.",
            )
    }

    object PrivacyShieldEngine {
        enum class CameraCutoffState { VERIFIED_ZERO_WATT, POWERED_ON, UNVERIFIED }
        enum class PinMatchKind { NORMAL, SILENT_DURESS, MISMATCH }

        data class SafetyClaim(val key: String, val value: String)
        data class MerklePassport(
            val merkleRootHex: String,
            val leafHashes: List<String>,
            val claims: List<SafetyClaim>,
            val generatedAtMs: Long,
        )

        fun verifyCameraZeroWatt(switchState: String?, powerWatts: Double?): CameraCutoffState {
            val sw = switchState?.trim()?.lowercase()
            if (sw == "on") return CameraCutoffState.POWERED_ON
            if (sw == "off" && powerWatts != null && powerWatts.isFinite() && powerWatts <= 0.5 && powerWatts >= 0.0) {
                return CameraCutoffState.VERIFIED_ZERO_WATT
            }
            return CameraCutoffState.UNVERIFIED
        }

        private const val PBKDF2_ITERATIONS = 120_000
        private const val PBKDF2_PREFIX = "pbkdf2$$PBKDF2_ITERATIONS$"

        private fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        private fun pbkdf2Hex(pin: String, saltHex: String, iterations: Int): String {
            val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), saltHex.toByteArray(Charsets.UTF_8), iterations, 256)
            val skf = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            return skf.generateSecret(spec).encoded.joinToString("") { "%02x".format(it) }
        }

        fun hashPinHex(pin: String, saltHex: String): String =
            "$PBKDF2_PREFIX${pbkdf2Hex(pin, saltHex, PBKDF2_ITERATIONS)}"

        fun needsHashUpgrade(hashHex: String): Boolean = !hashHex.startsWith("pbkdf2$")

        private fun matchesStoredHash(candidate: String, storedHash: String, saltHex: String): Boolean {
            val low = storedHash.trim().lowercase()
            if (low.startsWith("pbkdf2$")) {
                val parts = low.split('$')
                val iters = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(1_000, 1_000_000) ?: return false
                val digest = parts.getOrNull(2) ?: return false
                return CoreSecurityUtils.constantTimeEquals(pbkdf2Hex(candidate, saltHex, iters), digest)
            }
            return CoreSecurityUtils.constantTimeEquals(sha256Hex("$saltHex:$candidate".toByteArray(Charsets.UTF_8)), low)
        }

        fun evaluateDuressAwarePin(
            candidate: String,
            normalHashHex: String,
            duressHashHex: String?,
            saltHex: String,
        ): PinMatchKind {
            if (candidate.isBlank() || normalHashHex.isBlank()) return PinMatchKind.MISMATCH
            if (!duressHashHex.isNullOrBlank() && CoreSecurityUtils.constantTimeEquals(normalHashHex.lowercase(), duressHashHex.lowercase())) {
                return PinMatchKind.MISMATCH
            }
            return when {
                matchesStoredHash(candidate, normalHashHex, saltHex) -> PinMatchKind.NORMAL
                !duressHashHex.isNullOrBlank() && matchesStoredHash(candidate, duressHashHex, saltHex) -> PinMatchKind.SILENT_DURESS
                else -> PinMatchKind.MISMATCH
            }
        }

        object GlasshouseMerklePassport {
            private fun computeRoot(leaves: List<String>): String {
                if (leaves.isEmpty()) return sha256Hex("empty".toByteArray(Charsets.UTF_8))
                var level = leaves
                while (level.size > 1) {
                    val next = mutableListOf<String>()
                    var i = 0
                    while (i < level.size) {
                        val left = level[i]
                        val right = if (i + 1 < level.size) level[i + 1] else left
                        next += sha256Hex("$left|$right".toByteArray(Charsets.UTF_8))
                        i += 2
                    }
                    level = next
                }
                return level.first()
            }

            fun buildPassport(claims: List<SafetyClaim>, generatedAtMs: Long): MerklePassport {
                val sorted = claims.sortedBy { it.key.lowercase() }
                val leaves = sorted.map { c -> sha256Hex("${c.key}=${c.value}".toByteArray(Charsets.UTF_8)) }
                return MerklePassport(
                    merkleRootHex = computeRoot(leaves),
                    leafHashes = leaves,
                    claims = sorted,
                    generatedAtMs = generatedAtMs,
                )
            }

            fun verifyPassport(passport: MerklePassport): Boolean {
                val expectedLeaves = passport.claims.sortedBy { it.key.lowercase() }
                    .map { c -> sha256Hex("${c.key}=${c.value}".toByteArray(Charsets.UTF_8)) }
                if (expectedLeaves != passport.leafHashes) return false
                return CoreSecurityUtils.constantTimeEquals(computeRoot(expectedLeaves), passport.merkleRootHex.lowercase())
            }
        }
    }
}

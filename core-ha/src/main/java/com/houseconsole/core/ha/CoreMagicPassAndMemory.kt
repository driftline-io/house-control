package com.houseconsole.core.ha

import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure cross-platform engines for Wave 3 (Tap-to-Enter Magic Pass) and
 * Wave 4A (Private House Memory Black Box, Storyline & Slow Equipment Drift).
 */
object CoreMagicPassAndMemory {

    object MagicPassEngine {
        const val CMD_ISSUE = "house_control/issue_magic_pass"
        const val CMD_REVOKE = "house_control/revoke_magic_pass"
        const val CMD_LIST = "house_control/list_magic_passes"

        enum class MagicPassRole(val id: String, val label: String) {
            GUEST("guest", "Guest"),
            SITTER("sitter", "Babysitter"),
            STR("str", "Short-Term Stay"),
        }

        data class MagicPassSummary(
            val passId: String,
            val label: String,
            val role: String,
            val areaIds: List<String>,
            val expiresAtMs: Long,
            val tempMinC: Double,
            val tempMaxC: Double,
            val asleepMarkedAtMs: Long = 0L,
            val checkedOut: Boolean = false,
            val revoked: Boolean = false,
        )

        fun buildPassUrl(haBaseUrl: String, token: String): String {
            val base = haBaseUrl.trim().trimEnd('/')
            val safeTok = URLEncoder.encode(token.trim(), Charsets.UTF_8.name())
            return "$base/api/house_control/pass/$safeTok"
        }

        /** Standard NFC Forum URI RTD payload byte array (identifier code + UTF-8 remainder). */
        fun buildNfcNdefUriRecordBytes(url: String): ByteArray {
            val trimmed = url.trim()
            val (code, rest) = when {
                trimmed.startsWith("https://", ignoreCase = true) -> 0x04.toByte() to trimmed.substring(8)
                trimmed.startsWith("http://", ignoreCase = true) -> 0x03.toByte() to trimmed.substring(7)
                else -> 0x00.toByte() to trimmed
            }
            val restBytes = rest.toByteArray(Charsets.UTF_8)
            return byteArrayOf(code) + restBytes
        }

        private fun escapeWifiField(raw: String): String =
            raw.replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace(",", "\\,")
                .replace(":", "\\:")

        fun buildWifiQrString(ssid: String, password: String): String {
            val cleanSsid = ssid.trim()
            if (cleanSsid.isEmpty()) return ""
            val encSsid = escapeWifiField(cleanSsid)
            return if (password.isEmpty()) {
                "WIFI:T:nopass;S:$encSsid;;"
            } else {
                "WIFI:T:WPA;S:$encSsid;P:${escapeWifiField(password)};;"
            }
        }
    }

    object HouseMemoryEngine {
        data class CausalChainNode(
            val id: Long,
            val tsMs: Long,
            val kind: String,
            val actor: String,
            val entityId: String,
            val status: String,
            val contextId: String = "",
            val parentId: String = "",
        )

        data class StorylineItem(
            val tsMs: Long,
            val category: String,
            val title: String,
            val detail: String,
            val entityId: String? = null,
        )

        data class DriftForecast(
            val entityId: String,
            val label: String,
            val baselineAvg: Double,
            val recentAvg: Double,
            val driftPct: Int,
            val severity: String,
            val advice: String,
        )

        fun formatCausalChain(nodes: List<CausalChainNode>): String {
            if (nodes.isEmpty()) return "No recorded cause chain yet."
            return nodes.joinToString(" → ") { n ->
                val who = n.actor.ifBlank { n.kind }
                val target = n.entityId.ifBlank { n.kind }
                "$who ($target: ${n.status})"
            }
        }

        fun groupWhileYouWereOut(items: List<StorylineItem>): Map<String, List<StorylineItem>> =
            items.sortedByDescending { it.tsMs }
                .groupBy { it.category.trim().ifBlank { "Activity" } }

        /**
         * Detects slow HVAC / appliance performance drift across baseline vs recent samples.
         * Flags `higherIsBetter = true` drops >= 22% (e.g., °C/hr cooling rate) or
         * `higherIsBetter = false` rises >= 28% (e.g., kWh/cycle or runtime).
         */
        fun detectSlowEquipmentDrift(
            entityId: String,
            label: String,
            baselineSamples: List<Double>,
            recentSamples: List<Double>,
            higherIsBetter: Boolean = true,
        ): DriftForecast? {
            val base = baselineSamples.filter { it.isFinite() && it > 0.0 }
            val recent = recentSamples.filter { it.isFinite() && it > 0.0 }
            if (base.size < 4 || recent.size < 3) return null
            val baseAvg = base.average()
            val recentAvg = recent.average()
            if (baseAvg <= 1e-6) return null
            val pctChange = ((recentAvg - baseAvg) / baseAvg) * 100.0
            return if (higherIsBetter) {
                if (pctChange > -22.0) null else {
                    val drop = abs(pctChange).roundToInt()
                    DriftForecast(
                        entityId = entityId,
                        label = label,
                        baselineAvg = baseAvg,
                        recentAvg = recentAvg,
                        driftPct = drop,
                        severity = if (drop >= 35) "high" else "watch",
                        advice = "$label output dropped ~$drop% vs baseline — consider checking filters, coils, or vents.",
                    )
                }
            } else {
                if (pctChange < 28.0) null else {
                    val rise = pctChange.roundToInt()
                    DriftForecast(
                        entityId = entityId,
                        label = label,
                        baselineAvg = baseAvg,
                        recentAvg = recentAvg,
                        driftPct = rise,
                        severity = if (rise >= 45) "high" else "watch",
                        advice = "$label usage climbed ~$rise% vs baseline — inspect seals, filters, or bearing wear.",
                    )
                }
            }
        }
    }
}

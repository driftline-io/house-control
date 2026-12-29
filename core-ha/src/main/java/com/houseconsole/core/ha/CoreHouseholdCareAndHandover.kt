package com.houseconsole.core.ha

/**
 * Pure cross-platform household care, ownership, quiet bedtime, settled streak, and
 * printable handover packet helpers for Wave 3.
 */
object AlertOwnershipPolicy {
    const val DEFAULT_CLAIM_MS = 4L * 60L * 60L * 1000L
    const val DEFAULT_SNOOZE_MS = 20L * 60L * 1000L

    data class AlertClaim(
        val alertKey: String,
        val claimedBy: String,
        val status: String, // "claimed" | "snoozed"
        val expiresAtMs: Long,
    )

    fun createClaim(alertKey: String, actor: String, nowMs: Long = System.currentTimeMillis()): AlertClaim =
        AlertClaim(
            alertKey = alertKey.trim(),
            claimedBy = actor.trim().ifBlank { "Household" },
            status = "claimed",
            expiresAtMs = nowMs + DEFAULT_CLAIM_MS,
        )

    fun createSnooze(
        alertKey: String,
        actor: String,
        nowMs: Long = System.currentTimeMillis(),
        snoozeMs: Long = DEFAULT_SNOOZE_MS,
    ): AlertClaim = AlertClaim(
        alertKey = alertKey.trim(),
        claimedBy = actor.trim().ifBlank { "Household" },
        status = "snoozed",
        expiresAtMs = nowMs + snoozeMs.coerceAtLeast(60_000L),
    )

    fun isSilenced(claim: AlertClaim?, nowMs: Long = System.currentTimeMillis()): Boolean =
        claim != null && nowMs < claim.expiresAtMs
}

object UrgentReceiptPolicy {
    private val SEEN_RE = Regex("""^Seen\s*[✓✔]?\s*\(([^)]+)\)\s*$""", RegexOption.IGNORE_CASE)

    fun formatSeenAck(readerName: String): String =
        "Seen ✓ (${readerName.trim().ifBlank { "Member" }})"

    fun extractSeenReaders(replies: List<String>): List<String> =
        replies.mapNotNull { r ->
            SEEN_RE.find(r.trim())?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()

    fun formatSeenSummary(readers: List<String>): String = when {
        readers.isEmpty() -> "No read receipts yet"
        readers.size == 1 -> "Seen by ${readers.first()}"
        else -> "Seen by ${readers.joinToString(", ")}"
    }

    fun needsUnreadNudge(
        sentAtMs: Long,
        readers: List<String>,
        nowMs: Long = System.currentTimeMillis(),
        thresholdMs: Long = 5L * 60L * 1000L,
    ): Boolean = readers.isEmpty() && nowMs - sentAtMs >= thresholdMs
}

object BedtimeQuietCheckEngine {
    val DEFAULT_SLEEPING_KEYWORDS = setOf("bed", "kid", "kids", "nursery", "sleep", "hall", "hallway")

    data class SimpleLight(val id: String, val name: String, val areaId: String, val on: Boolean, val brightnessPct: Int)
    data class SimpleArea(val id: String, val name: String)
    data class SimpleTvRoom(val roomId: String, val name: String, val areaId: String, val isOn: Boolean, val streamerAwake: Boolean)

    data class BedtimeQuietPlan(
        val dimLightIds: List<String>,
        val livingTvCaps: List<String>,
        val awakeSleepingStreamers: List<String>,
        val sleepingAreaIds: Set<String>,
        val summary: String,
    )

    fun evaluate(
        areas: List<SimpleArea>,
        lights: List<SimpleLight>,
        tvRooms: List<SimpleTvRoom>,
        sleepingKeywords: Set<String> = DEFAULT_SLEEPING_KEYWORDS,
    ): BedtimeQuietPlan {
        val sleepingIds = areas.filter { a ->
            val low = a.name.lowercase()
            sleepingKeywords.any { kw -> kw in low }
        }.map { it.id }.toSet()

        val dimLights = lights.filter { l ->
            l.on && l.areaId in sleepingIds && l.brightnessPct > 15
        }.map { it.id }

        val livingCaps = tvRooms.filter { tv ->
            tv.isOn && tv.areaId !in sleepingIds
        }.map { it.roomId }

        val awakeSleeping = tvRooms.filter { tv ->
            (tv.isOn || tv.streamerAwake) && tv.areaId in sleepingIds
        }.map { it.name.ifBlank { it.roomId } }

        val parts = buildList {
            if (dimLights.isNotEmpty()) add("Dim ${dimLights.size} light(s) to 15%")
            if (livingCaps.isNotEmpty()) add("Cap ${livingCaps.size} living TV(s) at 35%")
            if (awakeSleeping.isNotEmpty()) add("Awake in sleeping room: ${awakeSleeping.joinToString(", ")}")
        }
        return BedtimeQuietPlan(
            dimLightIds = dimLights,
            livingTvCaps = livingCaps,
            awakeSleepingStreamers = awakeSleeping,
            sleepingAreaIds = sleepingIds,
            summary = if (parts.isEmpty()) "Everything is already quiet for bedtime." else parts.joinToString(" · "),
        )
    }
}

object SettledStreakEngine {
    data class StreakState(
        val streakNights: Int = 0,
        val lastDateIso: String = "",
    )

    fun recordNight(
        prev: StreakState,
        dateIso: String,
        allDoorsLocked: Boolean,
        standbyClean: Boolean,
    ): StreakState {
        val cleanDate = dateIso.trim().take(10)
        if (cleanDate.isEmpty()) return prev
        if (!allDoorsLocked || !standbyClean) {
            return StreakState(streakNights = 0, lastDateIso = cleanDate)
        }
        if (prev.lastDateIso == cleanDate) return prev
        return StreakState(streakNights = prev.streakNights + 1, lastDateIso = cleanDate)
    }

    fun morningGreeting(state: StreakState): Pair<String, String>? {
        if (state.streakNights < 1) return null
        val n = state.streakNights
        return "${n} settled night${if (n == 1) "" else "s"} in a row" to "All doors locked & standby clean"
    }
}

object HandoverPacketEngine {
    data class HandoverConfig(
        val homeName: String,
        val guestWifiSsid: String = "",
        val guestWifiPassword: String = "",
        val waterShutoff: String = "",
        val gasShutoff: String = "",
        val breakerPanel: String = "",
        val emergencyContacts: String = "",
        val manualLockTips: String = "",
        val expiresAtIso: String = "",
    )

    fun escapeHtml(raw: String): String = buildString(raw.length) {
        raw.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    fun buildMarkdown(cfg: HandoverConfig): String = buildString {
        appendLine("# ${cfg.homeName.ifBlank { "Home" }} — Handover & Outage Sheet")
        if (cfg.expiresAtIso.isNotBlank()) appendLine("_Valid until: ${cfg.expiresAtIso}_")
        appendLine()
        if (cfg.guestWifiSsid.isNotBlank()) {
            appendLine("## Guest Wi-Fi")
            appendLine("- **Network:** ${cfg.guestWifiSsid}")
            if (cfg.guestWifiPassword.isNotBlank()) appendLine("- **Password:** ${cfg.guestWifiPassword}")
            appendLine()
        }
        appendLine("## Utility Shutoffs")
        appendLine("- **Water main:** ${cfg.waterShutoff.ifBlank { "Not specified" }}")
        appendLine("- **Gas shutoff:** ${cfg.gasShutoff.ifBlank { "Not specified" }}")
        appendLine("- **Breaker panel:** ${cfg.breakerPanel.ifBlank { "Not specified" }}")
        appendLine()
        appendLine("## Emergency Contacts")
        appendLine(cfg.emergencyContacts.ifBlank { "Add local contacts before printing." })
        appendLine()
        appendLine("## Manual Access & Lock Tips")
        appendLine(cfg.manualLockTips.ifBlank { "Keep a spare physical key accessible during power outages." })
    }.trim()

    fun buildPrintableHtml(cfg: HandoverConfig): String {
        val home = escapeHtml(cfg.homeName.ifBlank { "Home" })
        val expiry = cfg.expiresAtIso.takeIf { it.isNotBlank() }?.let { "<p class=\"meta\">Valid until: ${escapeHtml(it)}</p>" }.orEmpty()
        val wifi = if (cfg.guestWifiSsid.isNotBlank()) {
            "<section><h2>Guest Wi-Fi</h2><p><b>Network:</b> ${escapeHtml(cfg.guestWifiSsid)}<br>" +
                (if (cfg.guestWifiPassword.isNotBlank()) "<b>Password:</b> ${escapeHtml(cfg.guestWifiPassword)}" else "") +
                "</p></section>"
        } else ""
        return """
            <!doctype html><html lang="en"><head><meta charset="utf-8">
            <title>$home Handover Sheet</title>
            <style>
            body{font-family:-apple-system,Segoe UI,Roboto,sans-serif;max-width:720px;margin:24px auto;padding:16px;color:#111;line-height:1.45}
            h1{font-size:24px;margin-bottom:4px}.meta{color:#555;font-size:13px;margin-top:0}
            section{border:1px solid #d4d4d8;border-radius:10px;padding:12px 14px;margin:12px 0}
            h2{font-size:14px;text-transform:uppercase;letter-spacing:.06em;margin:0 0 6px;color:#334155}
            </style></head><body>
            <h1>$home — Handover &amp; Outage Sheet</h1>$expiry$wifi
            <section><h2>Utility Shutoffs</h2>
            <p><b>Water main:</b> ${escapeHtml(cfg.waterShutoff.ifBlank { "Not specified" })}<br>
            <b>Gas shutoff:</b> ${escapeHtml(cfg.gasShutoff.ifBlank { "Not specified" })}<br>
            <b>Breaker panel:</b> ${escapeHtml(cfg.breakerPanel.ifBlank { "Not specified" })}</p></section>
            <section><h2>Emergency Contacts</h2><p>${escapeHtml(cfg.emergencyContacts.ifBlank { "Add local contacts before printing." }).replace("\n", "<br>")}</p></section>
            <section><h2>Manual Access &amp; Lock Tips</h2><p>${escapeHtml(cfg.manualLockTips.ifBlank { "Keep a spare physical key accessible during power outages." }).replace("\n", "<br>")}</p></section>
            </body></html>
        """.trimIndent()
    }
}

package com.houseconsole.app.core

import kotlinx.serialization.Serializable

/**
 * #8 Local-Only STUN/TURN Privacy Settings for LAN/remote WebRTC calls.
 * Defaults to strict local-only mode so no public STUN server is contacted unless opted in.
 */
@Serializable
data class RtcPrivacyConfig(
    /** When true, only local LAN ICE candidates (and optional custom local TURN) are allowed. */
    val localOnly: Boolean = true,
    /** Optional self-hosted STUN URL (e.g., `stun:turn.home.local:3478`). */
    val customStunUrl: String = "",
    /** Optional self-hosted TURN URL (e.g., `turn:turn.home.local:3478`). */
    val customTurnUrl: String = "",
    val turnUsername: String = "",
    /** Opt-in toggle to allow built-in public STUN servers when [localOnly] is false. */
    val allowPublicStun: Boolean = false,
)

data class ResolvedIceServer(
    val url: String,
    val username: String = "",
)

object RtcPrivacyPolicy {
    const val DEFAULT_PUBLIC_STUN = "stun:stun.cloudflare.com:3478"

    fun isSafeIceUrl(raw: String): Boolean {
        val u = raw.trim().lowercase()
        return u.startsWith("stun:") ||
            u.startsWith("stuns:") ||
            u.startsWith("turn:") ||
            u.startsWith("turns:")
    }

    /**
     * Resolves the permitted ICE servers honoring strict local-only privacy settings.
     * Returns an empty list in strict LAN-only mode with no custom server configured.
     */
    fun resolveIceServers(config: RtcPrivacyConfig): List<ResolvedIceServer> {
        val out = mutableListOf<ResolvedIceServer>()
        val stun = config.customStunUrl.trim()
        if (stun.isNotBlank() && isSafeIceUrl(stun)) {
            out += ResolvedIceServer(stun)
        }
        val turn = config.customTurnUrl.trim()
        if (turn.isNotBlank() && isSafeIceUrl(turn)) {
            out += ResolvedIceServer(turn, username = config.turnUsername.trim())
        }
        if (!config.localOnly && config.allowPublicStun && out.isEmpty()) {
            out += ResolvedIceServer(DEFAULT_PUBLIC_STUN)
        }
        return out
    }

    fun privacySummary(config: RtcPrivacyConfig): String = when {
        config.customTurnUrl.isNotBlank() && isSafeIceUrl(config.customTurnUrl) ->
            "Using custom TURN server (${config.customTurnUrl.trim()})"
        config.localOnly ->
            "Local LAN only — no public STUN contacted"
        config.allowPublicStun ->
            "Public STUN enabled for remote calls"
        else ->
            "Local LAN only — public STUN disabled"
    }
}

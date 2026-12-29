package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Pure semver compatibility check and read-only command allowlist for the
 * `house_control` Home Assistant integration protocol.
 */
object ProtocolCompatibilityPolicy {
    val READ_ONLY_COMMANDS: Set<String> = setOf(
        HouseControlProtocol.CMD_PING,
        HouseControlProtocol.CMD_GET_STATE,
        HouseControlProtocol.CMD_SUBSCRIBE,
        HouseControlProtocol.CMD_GET_LEDGER,
        "house_control/audit_repairs",
        "house_control/export_backup",
    )

    @Serializable
    data class ProtocolCompatibility(
        val compatible: Boolean,
        val readOnlyReason: String? = null,
        val serverVersion: String = "",
        val serverMinClient: String = "",
    )

    private fun parseSemver(raw: String?): Triple<Int, Int, Int>? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val core = clean.substringBefore('-').substringBefore('+')
        val parts = core.split('.')
        if (parts.isEmpty() || parts.size > 3) return null
        val nums = parts.map { it.toIntOrNull() ?: return null }
        if (nums.any { it < 0 }) return null
        return Triple(nums[0], nums.getOrElse(1) { 0 }, nums.getOrElse(2) { 0 })
    }

    private fun compareSemver(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>): Int =
        compareValuesBy(a, b, { it.first }, { it.second }, { it.third })

    fun checkProtocolCompatibility(
        serverVersion: String?,
        serverMinClient: String?,
        clientVersion: String = HouseControlProtocol.PROTOCOL_VERSION,
        clientMinServer: String = HouseControlProtocol.MIN_CLIENT_PROTOCOL,
    ): ProtocolCompatibility {
        val sVerRaw = serverVersion?.trim().orEmpty()
        val sMinRaw = serverMinClient?.trim().orEmpty()
        if (sVerRaw.isEmpty()) return ProtocolCompatibility(compatible = true)
        val sVer = parseSemver(sVerRaw)
            ?: return ProtocolCompatibility(false, "Unrecognized HA Brain version ($sVerRaw). Update House Control.", sVerRaw, sMinRaw)
        val cVer = parseSemver(clientVersion)
            ?: return ProtocolCompatibility(false, "Unrecognized app protocol version ($clientVersion).", sVerRaw, sMinRaw)
        val cMin = parseSemver(clientMinServer) ?: Triple(0, 0, 0)
        val sMin = parseSemver(sMinRaw)
        return when {
            sVer.first != cVer.first -> ProtocolCompatibility(
                false,
                "Protocol mismatch: app v$clientVersion vs HA Brain v$sVerRaw. Update the older component.",
                sVerRaw,
                sMinRaw,
            )
            sMin != null && compareSemver(cVer, sMin) < 0 -> ProtocolCompatibility(
                false,
                "Update this app (v$clientVersion) — HA Brain v$sVerRaw requires v$sMinRaw+.",
                sVerRaw,
                sMinRaw,
            )
            compareSemver(sVer, cMin) < 0 -> ProtocolCompatibility(
                false,
                "Update Home Assistant house_control (v$sVerRaw) — this app requires v$clientMinServer+.",
                sVerRaw,
                sMinRaw,
            )
            else -> ProtocolCompatibility(true, null, sVerRaw, sMinRaw)
        }
    }

    fun checkPingCompatibility(pingResult: JsonObject?): ProtocolCompatibility =
        if (pingResult == null) ProtocolCompatibility(true)
        else checkProtocolCompatibility(
            serverVersion = HouseControlProtocol.strOrNull(pingResult, "protocol_version"),
            serverMinClient = HouseControlProtocol.strOrNull(pingResult, "min_client_protocol"),
        )

    fun isMutatingHouseControlCommand(type: String): Boolean =
        type.startsWith("house_control/") && type !in READ_ONLY_COMMANDS
}

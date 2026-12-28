package com.houseconsole.core.ha

import java.util.Locale

/**
 * Clean-room display masker for optional "Hide Hardware IDs" screen-share & screenshot privacy mode.
 * Masks MAC addresses, Wi-Fi BSSIDs, LAN IPs, and exact GPS coordinates in UI surfaces while keeping
 * short vendor/prefix hints readable for troubleshooting.
 */
object HardwareIdRedactor {

    fun maskMac(raw: String?, redact: Boolean): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty() || !redact) return clean
        val colonParts = clean.split(':').filter { it.isNotEmpty() }
        if (colonParts.size >= 4) {
            return "${colonParts[0]}:${colonParts[1]}:••:••:••:${colonParts.last()}"
        }
        val dashParts = clean.split('-').filter { it.isNotEmpty() }
        if (dashParts.size >= 4) {
            return "${dashParts[0]}-${dashParts[1]}-••-••-••-${dashParts.last()}"
        }
        return if (clean.length > 4) "${clean.take(4)}••••" else "••••"
    }

    fun maskIp(raw: String?, redact: Boolean): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty() || !redact) return clean
        val v4 = clean.split('.')
        if (v4.size == 4 && v4.all { it.toIntOrNull() in 0..255 }) {
            return "${v4[0]}.${v4[1]}.•••.•••"
        }
        if (':' in clean) {
            val head = clean.substringBefore(':').ifBlank { "fe80" }
            return "$head::••••"
        }
        return "•••.•••"
    }

    fun maskCoords(lat: Double?, lon: Double?, redact: Boolean): String? {
        if (lat == null || lon == null) return null
        if (redact) return "Location hidden"
        return String.format(Locale.US, "%.4f, %.4f", lat, lon)
    }
}

package com.houseconsole.tv.core

import com.houseconsole.core.ha.HaUrlPolicy

/**
 * TV wrapper delegating directly to the shared [HaUrlPolicy] in `:core-ha`
 * so URL normalization, LAN detection, and origin checks stay consistent across all targets.
 */
object TvUrlPolicy {
    fun normalizeUrl(raw: String, defaultHttps: Boolean): String = HaUrlPolicy.normalizeUrl(raw, defaultHttps)
    fun isLocalAddress(urlOrHost: String): Boolean = HaUrlPolicy.isLocalAddress(urlOrHost)
    fun isLocalHost(hostRaw: String): Boolean = HaUrlPolicy.isLocalHost(hostRaw)
    fun originKey(url: String): String? = HaUrlPolicy.originKey(url)
    fun sameOrigin(a: String, b: String): Boolean = HaUrlPolicy.isSameOrigin(a, b)
    fun toWebSocketUrl(baseUrl: String): String = HaUrlPolicy.toWebSocketUrl(baseUrl)
    fun isValidHaManifest(contentType: String?, body: String): Boolean = HaUrlPolicy.isValidHaManifest(contentType, body)
}


package com.porth.shell

import java.net.URI

internal class DeepLinkRouter(val home: String, origins: Array<String>) {
    private val allowed = origins.map { it.lowercase() }.toSet()

    fun destination(data: String?): String? {
        val link = data?.let { runCatching { URI(it) }.getOrNull() } ?: return null
        val scheme = link.scheme?.lowercase() ?: return null
        if (link.isOpaque || link.rawUserInfo != null || link.rawAuthority != null && link.host == null) return null
        val host = link.host.orEmpty()
        val web = scheme == "https"
        if (web && (host.isEmpty() || link.port !in setOf(-1, 443))) return null
        if (!web && link.port != -1) return null
        val origin = "$scheme://"
        if (origin + host.lowercase() !in allowed && (web || origin !in allowed)) return null

        // A custom scheme uses its authority as a route segment. HTTPS uses it for trust only.
        val route = listOf(if (web) "" else host, link.rawPath.orEmpty().trimStart('/'))
            .filter { it.isNotEmpty() }.joinToString("/")
        return buildString {
            append(home.substringBefore('#')).append("#/").append(route)
            link.rawQuery?.let { append('?').append(it) }
            link.rawFragment?.let { append('#').append(it) }
        }
    }
}

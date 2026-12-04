package com.looomix.windgap.core

import java.util.Locale

/** One WARP ingress candidate. */
data class Endpoint(val label: String, val host: String)

/**
 * The anycast addresses Cloudflare answers WARP handshakes on. The list stays
 * short on purpose: each entry is a different colo pool, and the phone picks one
 * by hand instead of running the desktop scanner, which needs a full WireGuard
 * handshake per candidate and a minute of battery to be worth it.
 */
object Endpoints {
    val automatic = Endpoint("自动（就近接入）", "162.159.192.1")

    val all: List<Endpoint> = listOf(
        automatic,
        Endpoint("162.159.192.1", "162.159.192.1"),
        Endpoint("162.159.193.1", "162.159.193.1"),
        Endpoint("162.159.195.1", "162.159.195.1"),
        Endpoint("188.114.96.1", "188.114.96.1"),
        Endpoint("188.114.97.1", "188.114.97.1"),
    )

    /**
     * Ports WARP listens on. 2408 is the default and the first thing a hostile
     * network eats; 500 and 4500 stay open far more often, and the registration
     * reply lists all of them under `config.peers[].endpoint.ports`.
     */
    val ports: List<Int> = listOf(2408, 500, 1701, 4500)

    /** Known hosts keep their label; anything else falls back to "自动". */
    fun byHost(host: String?): Endpoint =
        all.firstOrNull { it.host == host } ?: automatic

    /** Any host the user typed, including ones that are not in [all]. */
    fun mustFind(host: String?): Endpoint? {
        val clean = host?.trim().orEmpty()
        if (clean.isEmpty()) return null
        return all.firstOrNull { it.host == clean } ?: Endpoint(clean, clean)
    }

    /**
     * Accepts "1.2.3.4", "1.2.3.4:500", "[2606:4700::1]:2408" and
     * "engage.cloudflareclient.com:2408". Port defaults to 2408, and anything
     * that is not a host with an optional numeric port is rejected rather than
     * guessed at.
     */
    fun parseHostPort(input: String): Pair<String, Int>? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val host: String
        val port: Int
        if (text.startsWith("[")) {
            val end = text.indexOf(']')
            if (end <= 1) return null
            host = text.substring(1, end)
            val rest = text.substring(end + 1)
            port = if (rest.startsWith(":")) {
                rest.drop(1).toIntOrNull() ?: return null
            } else if (rest.isEmpty()) {
                2408
            } else {
                return null
            }
        } else {
            val colons = text.count { it == ':' }
            when {
                colons == 0 -> {
                    host = text
                    port = 2408
                }
                colons == 1 -> {
                    host = text.substringBefore(':')
                    port = text.substringAfter(':').toIntOrNull() ?: return null
                }
                else -> {
                    // Bare IPv6 literal: no port, no brackets.
                    host = text
                    port = 2408
                }
            }
        }
        if (host.isEmpty() || host.contains(' ')) return null
        if (port !in 1..65535) return null
        return host to port
    }

    /** Seconds as m:ss, hours as h:mm:ss — the same shapes the desktop clock uses. */
    fun clock(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        return if (s < 3600) {
            String.format(Locale.US, "%d:%02d", s / 60, s % 60)
        } else {
            String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
        }
    }

    fun bytes(v: Long): String {
        if (v < 1024) return "$v B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = v.toDouble() / 1024
        var i = 0
        while (value >= 1024 && i < units.lastIndex) {
            value /= 1024
            i++
        }
        return String.format(Locale.US, "%.1f %s", value, units[i])
    }
}

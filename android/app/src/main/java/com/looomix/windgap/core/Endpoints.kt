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

    fun byHost(host: String?): Endpoint =
        all.firstOrNull { it.host == host } ?: automatic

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

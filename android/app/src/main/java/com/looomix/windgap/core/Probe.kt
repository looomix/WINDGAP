package com.looomix.windgap.core

import java.net.InetSocketAddress
import java.net.Socket

/**
 * Cheap reachability signal for the endpoint list.
 *
 * A TCP connect to the WARP port answers in one RTT and needs no handshake, no
 * key, and no traffic through the tunnel, so the whole list can be ranked in
 * under two seconds. It is not a quality score: a port that accepts TCP can
 * still drop WireGuard, which is why [Paths] still walks candidates and why a
 * measurement never replaces the handshake check.
 */
object Probe {

    /** Milliseconds for a TCP connect, or null when the port is filtered. */
    fun measure(host: String, port: Int, timeoutMs: Int = 1_500): Long? = runCatching {
        val started = System.nanoTime()
        Socket().use { socket -> socket.connect(InetSocketAddress(host, port), timeoutMs) }
        (System.nanoTime() - started) / 1_000_000
    }.getOrNull()

    /**
     * Fastest first, unmeasured last, nothing dropped: a colo that ignores TCP
     * today may be the only one alive on another network, and the list is also
     * the manual picker.
     */
    fun rank(latency: Map<String, Long?>, order: List<String>): List<String> =
        order.sortedWith(
            compareBy({ latency[it] == null }, { latency[it] ?: Long.MAX_VALUE }),
        )

    fun label(ms: Long?): String = if (ms == null) "—" else "$ms ms"
}

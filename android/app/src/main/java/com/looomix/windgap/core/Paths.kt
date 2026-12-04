package com.looomix.windgap.core

/**
 * Order in which ingress candidates are probed.
 *
 * The shape matters more than the numbers: sweep the default port across every
 * endpoint first, because a network that kills UDP/2408 does it for all of them,
 * and only then widen to 500/1701/4500. That way a blocked port costs a few
 * hundred milliseconds per host instead of a full cartesian product.
 */
object Paths {

    const val MAX = 10

    fun plan(
        selectedHost: String,
        preferred: Pair<String, Int>?,
        endpoints: List<Endpoint> = Endpoints.all,
        ports: List<Int> = Endpoints.ports,
        limit: Int = MAX,
    ): List<Pair<String, Int>> {
        val hosts = buildList {
            add(selectedHost)
            add(Endpoints.automatic.host)
            endpoints.forEach { if (it.host !in this) add(it.host) }
        }.distinct()

        val ordered = mutableListOf<Pair<String, Int>>()
        if (preferred != null && preferred.first in hosts) ordered += preferred
        ports.forEach { port ->
            hosts.forEach { host ->
                val path = host to port
                if (path !in ordered) ordered += path
            }
        }
        return ordered.take(limit)
    }
}

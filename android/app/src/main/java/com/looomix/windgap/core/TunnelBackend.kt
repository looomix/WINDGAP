package com.looomix.windgap.core

/**
 * What the app needs from a tunnel engine. Two implementations exist: the
 * official WireGuard backend (one WARP peer, no routing) and the in-process
 * mihomo core (protocol matrix, rules, fake-ip DNS). The connect state machine
 * in [com.looomix.windgap.WindgapViewModel] is written against this interface so
 * both engines share the same retry, identity rotation and session handling.
 */
interface TunnelBackend {

    suspend fun up(account: WarpAccount, host: String, port: Int)

    suspend fun down()

    /** Received and transmitted bytes for the session, or null when unknown. */
    fun statistics(): Pair<Long, Long>?

    /**
     * True once the far side has answered. An interface coming up proves
     * nothing: a port that accepts the socket but drops WireGuard packets looks
     * identical until one handshake completes.
     */
    fun ready(): Boolean

    /** Short engine name for the about card. */
    val engineName: String

    /**
     * Why the last attempt failed, when the engine knows something the caller
     * cannot see — a missing VPN grant, a core that refused its config. Null
     * when there is nothing to add beyond "no answer".
     */
    fun failureReason(): String? = null
}

/** Chooses the engine for the next connection attempt. */
enum class Engine(val stored: String, val label: String) {
    WARP("warp", "WARP 直连"),
    KERNEL("kernel", "内核模式");

    companion object {
        fun of(stored: String?): Engine = entries.firstOrNull { it.stored == stored } ?: WARP
    }
}

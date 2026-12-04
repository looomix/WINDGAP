package com.looomix.windgap.core

/** An address the far side reports for this session's traffic. */
data class ExitInfo(val ip: String, val country: String?)

/**
 * What the app needs from a tunnel engine. Two implementations exist: the
 * official WireGuard backend (one WARP peer, no routing) and the in-process
 * mihomo core (port matrix, rules, fake-ip DNS). The connect state machine in
 * [com.looomix.windgap.WindgapViewModel] is written against this interface so
 * both engines share the same retry, identity rotation and session handling.
 */
interface TunnelBackend {

    suspend fun up(account: WarpAccount, host: String, port: Int)

    suspend fun down()

    /** Received and transmitted bytes for the session, or null when unknown. */
    fun statistics(): Pair<Long, Long>?

    /**
     * True only when traffic has actually left through the far side. An
     * interface coming up proves nothing — and neither does a live core: the
     * mihomo process answers on its controller whether or not its WARP outbound
     * ever completed a handshake, which is exactly how this app used to show
     * "connected" with zero bytes moving.
     */
    fun ready(): Boolean

    /** Round trip of the probe that made [ready] true, in ms, when known. */
    fun latencyMs(): Long? = null

    /**
     * The exit address as seen from outside. The kernel engine asks through its
     * own proxy port, so the answer is the address a website would see — not the
     * carrier address the app gets by asking directly, which is what made the
     * old exit field meaningless in kernel mode.
     */
    fun exitInfo(): ExitInfo? = null

    /** Short engine name for the about card. */
    val engineName: String

    /** Transport the session is using, as the home page labels it. */
    val transport: String
        get() = "WireGuard"

    /**
     * Why the last attempt failed, when the engine knows something the caller
     * cannot see — a missing VPN grant, a core that refused its config, or a Go
     * panic in the core process. Null when there is nothing to add.
     */
    fun failureReason(): String? = null
}

/** Chooses the engine for the next connection attempt. */
enum class Engine(val stored: String, val label: String, val blurb: String) {
    WARP("warp", "WARP 直连", "官方 WireGuard 库，单跳、最省电"),
    KERNEL("kernel", "内核模式", "内置 mihomo，多端口自选与分流"),
    ;

    companion object {
        fun of(stored: String?): Engine = entries.firstOrNull { it.stored == stored } ?: WARP
    }
}

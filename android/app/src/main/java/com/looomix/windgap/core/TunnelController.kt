package com.looomix.windgap.core

import android.content.Context
import com.wireguard.android.backend.Backend
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.StringReader

/**
 * Owns the single WireGuard tunnel. The official Android backend wraps a
 * userspace wireguard-go instance in a VpnService, so no root and no kernel
 * module is involved; the OS asks the user for VPN consent once.
 *
 * The backend is created lazily and reused: GoBackend keeps the service
 * connection, and building a second one would race the first. Its setState()
 * blocks until the interface is really up or down, so every call is pushed to
 * IO and the callers stay coroutines.
 */
class TunnelController(
    context: Context,
    private val onBackendState: (Tunnel.State) -> Unit,
) : TunnelBackend {

    private val appContext = context.applicationContext
    private val backend: Backend by lazy { GoBackend(appContext) }

    private val tunnel = object : Tunnel {
        override fun getName(): String = TUNNEL_NAME

        override fun onStateChange(newState: Tunnel.State) {
            onBackendState(newState)
        }
    }

    override val engineName: String = "WARP 直连（官方 WireGuard）"

    override suspend fun up(account: WarpAccount, host: String, port: Int) {
        val config = Config.parse(BufferedReader(StringReader(WgConfig.build(account, host, port))))
        withContext(Dispatchers.IO) {
            backend.setState(tunnel, Tunnel.State.UP, config)
        }
    }

    override suspend fun down() {
        withContext(Dispatchers.IO) {
            // A null config is the documented way to ask for DOWN; the backend
            // keeps the config itself once a tunnel has been brought up.
            backend.setState(tunnel, Tunnel.State.DOWN, null)
        }
    }

    /** Null when the backend has nothing to report yet, or the tunnel is down. */
    override fun statistics(): Pair<Long, Long>? = runCatching {
        val stats = backend.getStatistics(tunnel)
        stats.totalRx() to stats.totalTx()
    }.getOrNull()

    /**
     * Seconds since the last successful handshake, or null when this session has
     * not completed one. This is the only trustworthy "the peer answered"
     * signal: an interface can be UP while the far side drops every packet.
     */
    override fun ready(): Boolean = handshakeAgeSeconds() != null

    private fun handshakeAgeSeconds(): Long? = runCatching {
        val stats = backend.getStatistics(tunnel)
        val latest = stats.peers()
            .mapNotNull { stats.peer(it)?.latestHandshakeEpochMillis() }
            .maxOrNull() ?: 0L
        if (latest <= 0L) null else (System.currentTimeMillis() - latest) / 1000
    }.getOrNull()

    private companion object {
        const val TUNNEL_NAME = "windgap"
    }
}

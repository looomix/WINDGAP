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
 * module are involved; the OS asks the user for VPN consent once.
 *
 * The backend is created lazily and reused: GoBackend keeps the service
 * connection, and building a second one would race the first. Its setState()
 * blocks until the interface is really up or down, so every call is pushed to
 * IO and the callers stay coroutines.
 */
class TunnelController(
    context: Context,
    private val onBackendState: (Tunnel.State) -> Unit,
) {

    private val appContext = context.applicationContext
    private val backend: Backend by lazy { GoBackend(appContext) }

    private val tunnel = object : Tunnel {
        override fun getName(): String = TUNNEL_NAME

        override fun onStateChange(newState: Tunnel.State) {
            onBackendState(newState)
        }
    }

    suspend fun up(account: WarpAccount, host: String) {
        val config = Config.parse(BufferedReader(StringReader(WgConfig.build(account, host))))
        withContext(Dispatchers.IO) {
            backend.setState(tunnel, Tunnel.State.UP, config)
        }
    }

    suspend fun down() {
        withContext(Dispatchers.IO) {
            // A null config is the documented way to ask for DOWN; the backend
            // keeps the config itself once a tunnel has been brought up.
            backend.setState(tunnel, Tunnel.State.DOWN, null)
        }
    }

    /** Null when the backend has nothing to report yet, or the tunnel is down. */
    fun statistics(): Pair<Long, Long>? = runCatching {
        val stats = backend.getStatistics(tunnel)
        stats.totalRx() to stats.totalTx()
    }.getOrNull()

    private companion object {
        const val TUNNEL_NAME = "windgap"
    }
}

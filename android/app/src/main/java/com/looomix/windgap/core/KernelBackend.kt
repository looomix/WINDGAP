package com.looomix.windgap.core

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.looomix.windgap.KernelVpnService
import kotlinx.coroutines.delay
import java.net.HttpURLConnection
import java.net.URL

/**
 * Drives [KernelVpnService] as a [TunnelBackend].
 *
 * The service owns the descriptor and the core; this class only starts it,
 * waits for the engine to answer, and reads its counters back over the loopback
 * controller. Waiting is explicit because the service handshake is
 * asynchronous: startService returns before VpnService.establish() has a
 * descriptor, and reporting success that early would let the state machine
 * declare a dead engine up.
 */
class KernelBackend(context: Context) : TunnelBackend {

    private val appContext = context.applicationContext

    override val engineName: String = "mihomo (内置)"

    override suspend fun up(account: WarpAccount, host: String, port: Int) {
        val intent = Intent(appContext, KernelVpnService::class.java).apply {
            action = KernelVpnService.ACTION_CONNECT
            putExtra(KernelVpnService.EXTRA_HOST, host)
            putExtra(KernelVpnService.EXTRA_PORT, port)
        }
        ContextCompat.startForegroundService(appContext, intent)
    }

    override suspend fun down() {
        // Nothing to stop: starting the service just to tell it to quit would
        // spin up a foreground notification for a tunnel that never existed.
        if (!KernelVpnService.running) return
        val intent = Intent(appContext, KernelVpnService::class.java).apply {
            action = KernelVpnService.ACTION_DISCONNECT
        }
        runCatching { appContext.startService(intent) }
        // establish() and the core's own shutdown both take a beat; waiting on
        // the flag keeps "disconnected" from being reported while the TUN is
        // still up.
        repeat(20) {
            if (!KernelVpnService.running) return
            delay(100)
        }
    }

    /** Sum of the core's own counters: every connection it has carried. */
    override fun statistics(): Pair<Long, Long>? = runCatching {
        val body = get("/connections") ?: return null
        val up = Regex("\"uploadTotal\":(\\d+)").find(body)?.groupValues?.get(1)?.toLongOrNull()
        val down = Regex("\"downloadTotal\":(\\d+)").find(body)?.groupValues?.get(1)?.toLongOrNull()
        if (up == null || down == null) null else down to up
    }.getOrNull()

    override fun ready(): Boolean =
        KernelVpnService.running && get("/version") != null

    override fun failureReason(): String? = KernelVpnService.lastError

    private fun get(path: String): String? = runCatching {
        val url = URL("http://127.0.0.1:${KernelConfig.CONTROLLER_PORT}$path")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 1500
        conn.readTimeout = 2500
        try {
            if (conn.responseCode != 200) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}

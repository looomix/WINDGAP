package com.looomix.windgap.core

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.looomix.windgap.KernelVpnService
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder

/**
 * Drives [KernelVpnService] as a [TunnelBackend].
 *
 * The service lives in the `:core` process, so nothing here reads its fields.
 * State comes from [CoreState] (a small file both processes see), and everything
 * that proves the tunnel works comes from the core's loopback controller, which
 * is answered by the process that actually owns the packet stack.
 */
class KernelBackend(context: Context) : TunnelBackend {

    private val appContext = context.applicationContext

    @Volatile
    private var lastLatency: Long? = null

    /** Why the most recent exit probe failed, surfaced in the connect log. */
    @Volatile
    private var lastExitError: String? = null

    /**
     * When the current attempt began. [CoreState] is a file shared with the
     * `:core` process and survives reboots of that process, so an error left by
     * an earlier run (or an earlier launch) must not fail this one: only
     * snapshots written after this instant belong to the attempt in flight.
     */
    @Volatile
    private var attemptSince: Long = 0

    override val engineName: String = "mihomo 内核"

    override val transport: String = "WireGuard · 多端口"

    override suspend fun up(account: WarpAccount, host: String, port: Int) {
        attemptSince = System.currentTimeMillis()
        // Snapshot everything the other process needs. SharedPreferences is
        // per-process, so reading the store from :core would answer with
        // whatever it cached on its first start.
        val store = AccountStore(appContext)
        val options = KernelOptions(
            proxyPort = store.proxyPort(),
            allowLan = store.allowLan(),
            ipv6 = store.ipv6(),
            mode = store.kernelMode(),
            directDomains = KernelConfig.parseDomains(store.directDomains()),
            proxyDomains = KernelConfig.parseDomains(store.proxyDomains()),
            ports = account.ports,
            transport = store.transport(),
            customDns = KernelConfig.parseResolvers(store.customDns()),
            publishDns = store.publishDns(),
            dnsLeak = store.dnsLeak(),
            masque = store.masque(),
            inner = store.inner(),
            masqueInner = store.masqueInner(),
            appSplit = store.appSplit(),
            splitApps = store.splitApps(),
        )
        if (options.transport == KernelTransport.MASQUE_MM) NestState.clear(appContext.filesDir)
        runCatching { CoreRequest.write(appContext.filesDir, CoreRequest(account, options, host)) }

        val intent = Intent(appContext, KernelVpnService::class.java).apply {
            action = KernelVpnService.ACTION_CONNECT
            putExtra(KernelVpnService.EXTRA_HOST, host)
        }
        ContextCompat.startForegroundService(appContext, intent)
    }

    override suspend fun down() {
        val snap = CoreState.read(appContext)
        if (!snap.running) return
        val intent = Intent(appContext, KernelVpnService::class.java).apply {
            action = KernelVpnService.ACTION_DISCONNECT
        }
        runCatching { appContext.startService(intent) }
        // establish() and the core's own shutdown both take a beat; waiting on
        // the flag keeps "disconnected" from being reported while the TUN is
        // still up.
        repeat(20) {
            if (!CoreState.read(appContext).running) return
            delay(100)
        }
    }

    /** Sum of the core's own counters: every connection it has carried. */
    override fun statistics(): Pair<Long, Long>? = runCatching {
        if (AccountStore(appContext).transport() == KernelTransport.MASQUE_MM) return null
        val body = get("/connections") ?: return null
        val up = Regex("\"uploadTotal\":(\\d+)").find(body)?.groupValues?.get(1)?.toLongOrNull()
        val down = Regex("\"downloadTotal\":(\\d+)").find(body)?.groupValues?.get(1)?.toLongOrNull()
        if (up == null || down == null) null else down to up
    }.getOrNull()

    /**
     * A live controller only proves the Go runtime is up. This asks the core to
     * carry one HTTP request through the selected outbound; the delay that comes
     * back is the first honest evidence that a WARP handshake completed and
     * packets are coming back.
     */
    override fun ready(): Boolean {
        val snap = CoreState.read(appContext)
        if (!snap.running) return false
        if (snap.since >= attemptSince && snap.error != null) return false
        // MASQUE in MASQUE is carried by the bridge, not by the core: there is
        // no controller to ask, and "up" means the two layers answered an ICMP
        // echo through the finished tunnel.
        if (AccountStore(appContext).transport() == KernelTransport.MASQUE_MM) {
            val nest = NestState.read(appContext.filesDir)
            return nest.since >= attemptSince && nest.up
        }
        if (get("/version") == null) return false
        val delay = urlTest() ?: return false
        lastLatency = delay
        return true
    }

    override fun latencyMs(): Long? = lastLatency

    /**
     * Asks the core to fetch the exit address through the tunnel's own proxy
     * port. The app itself is excluded from the TUN (its own upstream sockets
     * must not be recaptured), so a direct request would report the carrier
     * address — the exact wrong answer the previous build printed in kernel
     * mode.
     *
     * More than one source is walked before giving up. The data plane has
     * already been proven by [ready], so a single endpoint being briefly
     * blocked, 403'd or slow through this carrier is not the same as having no
     * exit; Cloudflare's trace in particular can be unreachable on some mobile
     * networks while the tunnel itself carries traffic fine. The desktop client
     * probes the same kind of multi-source list through the mixed port.
     */
    override fun exitInfo(): ExitInfo? = runCatching {
        // The nest transport carries its own exit probe inside the bridge; the
        // service polls it into [NestState], so read that back instead of
        // pretending a mixed-port request would be honest here.
        if (AccountStore(appContext).transport() == KernelTransport.MASQUE_MM) {
            val nest = NestState.read(appContext.filesDir)
            val ip = nest.exitIp
            if (ip != null) return ExitInfo(ip, nest.exitCountry)
            lastExitError = "套娃出口探测尚未返回"
            return null
        }
        val port = coreProxyPort()
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
        lastExitError = null
        // Source order mirrors the desktop client and the reference app:
        // speed.cloudflare.com/meta answers the exit IP and country in one JSON
        // body and is the most reliable Cloudflare echo. The two non-Cloudflare
        // echoes come before Cloudflare's own trace on purpose — an exit that
        // can reach ip-api/ipify but cannot reach cloudflare.com still answers
        // here, instead of spending the whole probe budget on a blocked trace.
        // The Cloudflare trace stays as the last-resort fallback.
        probeMeta(proxy, META_URL, META_REFERER)
            ?: probeIpApi(proxy, "http://ip-api.com/json?fields=query,countryCode")
            ?: probeIpify(proxy, "https://api.ipify.org")
            ?: probeTrace(proxy, "https://www.cloudflare.com/cdn-cgi/trace")
    }.getOrNull()

    /** Reason the last exit probe could not produce an address, if any. */
    fun lastExitError(): String? = lastExitError

    /** Cloudflare speed endpoint: one JSON body carries clientIp and country. */
    private fun probeMeta(proxy: Proxy, url: String, referer: String): ExitInfo? {
        val body = fetchBody(proxy, url, referer) ?: return null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val ip = json.optString("clientIp").takeIf { isIpLiteral(it) } ?: return null
        val loc = json.optString("country").takeIf { it.isNotBlank() }
        return ExitInfo(ip, loc)
    }

    /** Non-Cloudflare plain-HTTP echo: JSON with `query` and `countryCode`. */
    private fun probeIpApi(proxy: Proxy, url: String): ExitInfo? {
        val body = fetchBody(proxy, url, null) ?: return null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val ip = json.optString("query").takeIf { isIpLiteral(it) } ?: return null
        val loc = json.optString("countryCode").takeIf { it.isNotBlank() }
        return ExitInfo(ip, loc)
    }

    /** Cloudflare trace: carries both the exit IP and its country/colo code. */
    private fun probeTrace(proxy: Proxy, url: String): ExitInfo? {
        val body = fetchBody(proxy, url) ?: return null
        val map = body.lineSequence()
            .mapNotNull { line ->
                val i = line.indexOf('=')
                if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
            }
            .toMap()
        val ip = map["ip"] ?: return null
        if (!isIpLiteral(ip)) return null
        return ExitInfo(ip, map["loc"])
    }

    /** Non-Cloudflare echo: answers with the bare address; no country code. */
    private fun probeIpify(proxy: Proxy, url: String): ExitInfo? {
        val body = fetchBody(proxy, url) ?: return null
        val ip = body.trim()
        if (!isIpLiteral(ip)) return null
        return ExitInfo(ip, null)
    }

    /**
     * One request through the core's mixed port. Records the real failure
     * reason on [lastExitError] instead of dropping it silently, so the next
     * connect log distinguishes a blocked resolver from a stalled outbound.
     */
    private fun fetchBody(proxy: Proxy, url: String, referer: String? = null): String? {
        val conn = (URL(url).openConnection(proxy) as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 5_000
            if (referer != null) setRequestProperty("Referer", referer)
        }
        return try {
            if (conn.responseCode !in 200..299) {
                lastExitError = "HTTP ${conn.responseCode}"
                return null
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (t: Throwable) {
            lastExitError = t.message ?: t.javaClass.simpleName
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun isIpLiteral(value: String): Boolean {
        if (value.isBlank() || value.length > 45) return false
        return IPV4_REGEX.matches(value) || value.count { it == ':' } >= 2
    }

    private val IPV4_REGEX = Regex(
        "^(25[0-5]|2[0-4]\\d|1?\\d?\\d)\\." +
            "(25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.".repeat(2) +
            "(25[0-5]|2[0-4]\\d|1?\\d?\\d)$",
    )

    override fun failureReason(): String? {
        val snap = CoreState.read(appContext)
        if (snap.since >= attemptSince && snap.error != null) return snap.error
        // Only meaningful while the nest transport is selected: a stale message
        // from a previous attempt must not fail a later WireGuard run.
        if (AccountStore(appContext).transport() != KernelTransport.MASQUE_MM) return null
        val nest = NestState.read(appContext.filesDir)
        return if (nest.since >= attemptSince) nest.error else null
    }

    /** The mixed port the core was started with, read from its own config file. */
    private fun coreProxyPort(): Int = runCatching {
        val file = java.io.File(appContext.filesDir, "core-config.yaml")
        if (!file.exists()) return@runCatching KernelConfig.SOCKS_PORT
        val line = file.readLines().firstOrNull { it.startsWith("mixed-port:") }
            ?: return@runCatching KernelConfig.SOCKS_PORT
        line.substringAfter(':').trim().toIntOrNull() ?: KernelConfig.SOCKS_PORT
    }.getOrDefault(KernelConfig.SOCKS_PORT)

    private fun urlTest(): Long? = runCatching {
        val target = URLEncoder.encode("http://cp.cloudflare.com/generate_204", "UTF-8")
        val body = get("/proxies/PROXY/delay?timeout=5000&url=$target") ?: return null
        Regex("\"delay\":(\\d+)").find(body)?.groupValues?.get(1)?.toLongOrNull()
            ?.takeIf { it >= 0 }
    }.getOrNull()

    private fun get(path: String): String? = runCatching {
        val url = URL("http://127.0.0.1:${KernelConfig.CONTROLLER_PORT}$path")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 1500
        conn.readTimeout = 6000
        try {
            if (conn.responseCode != 200) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private companion object {
        const val META_URL = "https://speed.cloudflare.com/meta"
        const val META_REFERER = "https://speed.cloudflare.com"
    }
}

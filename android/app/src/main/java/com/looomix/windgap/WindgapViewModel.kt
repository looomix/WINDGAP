package com.looomix.windgap

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.looomix.windgap.core.AccountStore
import com.looomix.windgap.core.ConfigImport
import com.looomix.windgap.core.Engine
import com.looomix.windgap.core.Endpoints
import com.looomix.windgap.core.ExitInfo
import com.looomix.windgap.core.KernelBackend
import com.looomix.windgap.core.KernelConfig
import com.looomix.windgap.core.AppSplit
import com.looomix.windgap.core.KernelMode
import com.looomix.windgap.core.KernelTransport
import com.looomix.windgap.core.MasqueRegistrar
import com.looomix.windgap.core.Paths
import com.looomix.windgap.core.Probe
import com.looomix.windgap.core.TunnelBackend
import com.looomix.windgap.core.TunnelController
import com.looomix.windgap.core.WarpAccount
import com.looomix.windgap.core.WarpRegistrar
import com.wireguard.android.backend.Tunnel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ThemeMode(val stored: String) {
    SYSTEM("auto"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun of(stored: String?): ThemeMode =
            entries.firstOrNull { it.stored == stored } ?: SYSTEM
    }
}

enum class Phase { DOWN, CONNECTING, UP, ERROR }

data class LogLine(val at: String, val text: String, val warn: Boolean = false)

data class UiState(
    val phase: Phase = Phase.DOWN,
    val account: WarpAccount? = null,
    val endpointHost: String = Endpoints.automatic.host,
    val exitIp: String? = null,
    val exitCountry: String? = null,
    /** True when the current transport cannot (or must not) disclose an exit. */
    val noExit: Boolean = false,
    /** Round trip through the tunnel, measured by the engine's own probe. */
    val latencyMs: Long? = null,
    val startedAt: Long? = null,
    val rxBytes: Long = 0,
    val txBytes: Long = 0,
    /** Bytes per second, sampled once a second while connected. */
    val rxRate: Float = 0f,
    val txRate: Float = 0f,
    val rxSeries: List<Float> = emptyList(),
    val txSeries: List<Float> = emptyList(),
    val peakRate: Float = 0f,
    val logs: List<LogLine> = emptyList(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val busy: Boolean = false,
    val error: String? = null,
    /** "第 3/10 次 · 162.159.192.1:500" while a connect is walking candidates. */
    val progress: String? = null,
    /** Endpoint:port that actually answered, shown in the session card. */
    val connectedPath: String? = null,
    val identities: Int = 0,
    /** Port the user pinned, or 2408 when the sweep order decides. */
    val port: Int = 2408,
    /** Endpoint host -> TCP round trip in ms, empty until "测速" runs. */
    val latency: Map<String, Long?> = emptyMap(),
    val probing: Boolean = false,
    /** Which engine the next connect uses; the current one while up. */
    val engine: Engine = Engine.WARP,
    val kernelMode: KernelMode = KernelMode.GLOBAL,
    /** Name of the engine currently carrying (or attempting) the tunnel. */
    val engineName: String = "",
    val transport: String = "WireGuard",
    /** Core settings; only the kernel engine reads them. */
    val proxyPort: Int = 7890,
    val allowLan: Boolean = false,
    val ipv6: Boolean = false,
    val directDomains: String = "",
    val proxyDomains: String = "",
    /** Kernel engine wire format: WireGuard or AmneziaWG. */
    val kernelTransport: KernelTransport = KernelTransport.WIREGUARD,
    /** Per-app routing preset plus the packages it names. */
    val appSplit: AppSplit = AppSplit.OFF,
    val splitApps: Set<String> = emptySet(),
    /** Custom resolvers, comma separated as typed; empty means Cloudflare's pair. */
    val customDns: String = "",
    val publishDns: Boolean = true,
    val dnsLeak: Boolean = true,
    val autoBoot: Boolean = false,
    val autoConnect: Boolean = false,
    val favorites: Set<String> = emptySet(),
)

/**
 * Holds the tunnel, the registered identities and a bounded log ring. Anything
 * that touches the network or the backend runs on IO; the UI only reads [state].
 */
class WindgapViewModel(app: Application) : AndroidViewModel(app) {

    private val store = AccountStore(app)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val warp = TunnelController(app) { backendState -> onBackendState(backendState) }
    private val kernel = KernelBackend(app)

    /**
     * The engine for the attempt about to run. The choice is frozen at connect
     * time: swapping mid-session would leave the other engine's interface open.
     */
    private var backend: TunnelBackend = warp

    private var ticker: Job? = null
    private var exitJob: Job? = null
    private var attemptJob: Job? = null
    private val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    /**
     * The engine frozen at connect time. WireGuard's VpnService reports its own
     * state changes, and once the kernel engine owns the single VPN slot the
     * system revokes the WireGuard interface — those events are not ours to act
     * on, and acting on them made the home button flip between up and down.
     */
    private var activeEngine: Engine = Engine.WARP

    /** The physical network the current session was built on. */
    private var sessionNetwork: Network? = null

    /** Last counter reading, so the ticker can turn totals into a rate. */
    private var lastStats: Pair<Long, Long>? = null
    private var lastStatsAt: Long = 0

    /**
     * A phone changes networks constantly. Rebuilding the tunnel on the new one
     * is cheaper than letting the user discover that Wi-Fi to cellular killed a
     * working session — the old socket is gone either way.
     */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            // The tunnel's own interface is a "new network" too. Rebuilding on
            // it would tear the tunnel down, bring it back up, see the same
            // event again and repeat for as long as the phone is on.
            if (isVpn(network)) return

            val previous = sessionNetwork
            sessionNetwork = network
            if (previous == null || previous == network) return
            if (_state.value.phase != Phase.UP) return

            log("网络已切换，重建隧道", warn = true)
            viewModelScope.launch { runConnect(keepSession = true) }
        }

        override fun onLost(network: Network) {
            if (isVpn(network)) return
            if (sessionNetwork == network) sessionNetwork = null
        }

        private fun isVpn(network: Network): Boolean =
            connectivity?.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ?: false
    }

    init {
        store.dropLegacyMasqueKeys()
        val account = store.load()
        _state.update {
            it.copy(
                account = account,
                theme = ThemeMode.of(store.theme()),
                endpointHost = store.endpoint() ?: Endpoints.automatic.host,
                identities = store.count(),
                port = store.port() ?: 2408,
                engine = store.engine(),
                kernelMode = store.kernelMode(),
                proxyPort = store.proxyPort(),
                allowLan = store.allowLan(),
                ipv6 = store.ipv6(),
                directDomains = store.directDomains(),
                proxyDomains = store.proxyDomains(),
                kernelTransport = store.transport(),
                appSplit = store.appSplit(),
                splitApps = store.splitApps(),
                customDns = store.customDns(),
                publishDns = store.publishDns(),
                dnsLeak = store.dnsLeak(),
                autoBoot = store.autoBoot(),
                autoConnect = store.autoConnect(),
                favorites = store.favorites(),
            )
        }
        log(if (account == null) "未找到设备身份，首次连接会注册一个新的 WARP 账号" else "已载入本机 WARP 身份")
        runCatching { connectivity?.registerDefaultNetworkCallback(networkCallback) }
    }

    // ---------------------------------------------------------------- actions

    fun connect() {
        if (_state.value.busy || _state.value.phase == Phase.UP) return
        activeEngine = _state.value.engine
        backend = if (activeEngine == Engine.KERNEL) kernel else warp
        _state.update {
            it.copy(
                engineName = backend.engineName,
                // The kernel backend carries any of the six transports, so its
                // session label must follow the one actually selected — not the
                // "WireGuard · 多端口" placeholder the backend is named after.
                transport = if (activeEngine == Engine.KERNEL) store.transport().label else backend.transport,
            )
        }
        attemptJob = viewModelScope.launch { runConnect() }
    }

    fun disconnect() {
        attemptJob?.cancel()
        viewModelScope.launch {
            _state.update { it.copy(busy = true, progress = null) }
            runCatching {
                withContext(Dispatchers.IO) { backend.down() }
            }.onFailure { log("断开时出错：${it.message}", warn = true) }
            markDown("已断开")
        }
    }

    /**
     * Connects on launch when the user asked for it and consent is still on
     * file. VpnService.prepare() returning null means the grant is valid; a
     * non-null intent needs the activity, which only the UI can show.
     */
    fun maybeAutoConnect() {
        if (!store.autoConnect()) return
        if (_state.value.phase != Phase.DOWN || _state.value.busy) return
        viewModelScope.launch {
            val needs = runCatching { VpnService.prepare(getApplication()) }.getOrNull()
            if (needs == null) {
                log("已在设置中开启「启动后自动连接」")
                connect()
            } else {
                log("自动连接已跳过：VPN 授权需要重新确认", warn = true)
            }
        }
    }

    /**
     * Walks candidate paths: for each port, every endpoint, one handshake probe
     * each. `setState` succeeding only proves the interface came up, so a probe
     * waits for traffic to come back before declaring the path good.
     */
    private suspend fun runConnect(keepSession: Boolean = false) {
        val started = if (keepSession) _state.value.startedAt else null
        _state.update {
            it.copy(busy = true, phase = Phase.CONNECTING, error = null, progress = null)
        }
        if (keepSession) runCatching { withContext(Dispatchers.IO) { backend.down() } }

        var account: WarpAccount = _state.value.account ?: registerIdentity() ?: return

        // MASQUE and GOOL need a credential the plain WireGuard identity does not
        // carry: an EC enrolment for one, a second device for the other. Doing it
        // here, before the interface is built, keeps the core from starting with
        // a config that is missing half of its chain.
        if (activeEngine == Engine.KERNEL) {
            val problem = ensureTransportAssets(account)
            if (problem != null) {
                _state.update { it.copy(phase = Phase.ERROR, busy = false, progress = null, error = problem) }
                log(problem, warn = true)
                return
            }
        }

        val allPaths = planPaths(_state.value.endpointHost)
        // The kernel tries every port inside one config (one outbound each, a
        // url-test group picks the live one). Restarting the core per port would
        // tear the interface down four times for nothing.
        val paths = if (activeEngine == Engine.KERNEL) allPaths.take(1) else allPaths
        val waitMillis = when {
            // The nest dials two edges and waits for an echo before it reports
            // up; 25 s was cutting it off mid-handshake on mobile networks.
            store.transport() == KernelTransport.MASQUE_MM -> MM_NEST_READY_WAIT
            activeEngine == Engine.KERNEL -> KERNEL_READY_WAIT
            else -> WARP_READY_WAIT
        }
        var switchedIdentity = false
        var attempt = 0

        while (attempt < paths.size) {
            val (host, port) = paths[attempt]
            attempt++
            val nest = store.transport() == KernelTransport.MASQUE_MM
            val label = if (nest) "第 $attempt/${paths.size} 次 · 双层隧道" else "第 $attempt/${paths.size} 次 · $host:$port"
            _state.update { it.copy(progress = label) }
            log(if (nest) "正在建立双层隧道" else "正在接入 $host:$port")

            val up = runCatching { withContext(Dispatchers.IO) { backend.up(account, host, port) } }
            if (up.isFailure) {
                log("接口未能建立：${humanize(up.exceptionOrNull())}", warn = true)
                runCatching { withContext(Dispatchers.IO) { backend.down() } }
                delay(backoff(attempt))
                continue
            }

            if (awaitHandshake(waitMillis)) {
                if (!nest) store.setLastPath(host, port)
                log(if (nest) "双层隧道已建立" else "出口已确认 · $host:$port")
                _state.update {
                    it.copy(connectedPath = if (nest) "双层隧道" else "$host:$port", latencyMs = backend.latencyMs())
                }
                markUp(started)
                return
            }

            val reason = backend.failureReason()
            log(reason ?: "$host:$port 没有回应", warn = true)
            runCatching { withContext(Dispatchers.IO) { backend.down() } }
            delay(backoff(attempt))

            // One more identity is cheaper than another round of dead ports.
            if (activeEngine == Engine.WARP && !switchedIdentity && attempt >= paths.size / 2) {
                val next = store.rotate(account)
                if (next != null) {
                    switchedIdentity = true
                    account = next
                    _state.update { it.copy(account = next) }
                    log("换用另一个身份 ${next.shortId} 继续尝试")
                }
            }
        }

        runCatching { withContext(Dispatchers.IO) { backend.down() } }
        val message = backend.failureReason()
            ?: if (store.transport() == KernelTransport.MASQUE_MM) {
                "双层隧道未在 ${MM_NEST_READY_WAIT / 1000} 秒内建立：外层或内层握手失败"
            } else if (activeEngine == Engine.KERNEL) {
                "内核已启动，但没有一条线路完成握手：当前网络可能封了 WARP 的 UDP 端口"
            } else {
                "端口与接入点都试过了，未建立隧道"
            }
        _state.update { it.copy(phase = Phase.ERROR, busy = false, progress = null, error = message) }
        log(message, warn = true)
        pullKernelLog(quiet = true)
    }

    /**
     * Copies the core's own trace into the app log. The core is a black box from
     * Java's side: without this the app can only say "no handshake", which is
     * what "日志显示内容太少" was about.
     */
    fun pullKernelLog(quiet: Boolean = false) {
        viewModelScope.launch {
            val tail = withContext(Dispatchers.IO) {
                runCatching {
                    val file = java.io.File(getApplication<Application>().filesDir, "core.log")
                    if (!file.exists()) return@runCatching ""
                    val lines = file.readLines()
                    lines.takeLast(60).joinToString("\n")
                }.getOrDefault("")
            }
            if (tail.isBlank()) {
                if (!quiet) log("内核还没有写日志：可能尚未启动到会写日志的阶段")
                return@launch
            }
            if (!quiet) log("—— 内核日志 ——")
            tail.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                val warn = listOf("error", "failed", "timeout", "refused", "denied").any {
                    line.contains(it, ignoreCase = true)
                }
                _state.update { st ->
                    st.copy(
                        logs = (st.logs + LogLine(
                            at = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()),
                            text = "core: ${line.take(300)}",
                            warn = warn,
                        )).takeLast(300),
                    )
                }
            }
        }
    }

    /**
     * Polls until the engine proves it carries traffic. The budget is measured
     * against elapsed wall time, not poll rounds: [ready] can block on the
     * core's own delay probe for several seconds per call, so a round count
     * would either strand a slow-but-live handshake or hang past the intended
     * cap. The kernel gets the longest budget because its first start also
     * parses a config, spins up listeners, and for GOOL chains two WARP
     * handshakes before the data plane answers.
     */
    private suspend fun awaitHandshake(waitMillis: Long): Boolean {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < waitMillis) {
            delay(400)
            // ready() hits the core's loopback controller, so it must not run
            // on the main dispatcher.
            val alive = withContext(Dispatchers.IO) { backend.ready() }
            if (alive) return true
            // A hard failure (no consent, config refused, core crashed) never
            // becomes ready; waiting out the budget would only delay the reason.
            if (backend.failureReason() != null) return false
        }
        return false
    }

    private companion object {
        const val WARP_READY_WAIT = 6_000L
        const val KERNEL_READY_WAIT = 60_000L
        const val MM_NEST_READY_WAIT = 60_000L
        const val SERIES_POINTS = 60
    }

    private fun backoff(attempt: Int): Long = (attempt * 400L).coerceAtMost(2_000L)

    /** Fastest first: the selected endpoint on the pinned port, then widen. */
    internal fun planPaths(selectedHost: String): List<Pair<String, Int>> =
        Paths.plan(selectedHost, store.lastPath(), ports = orderedPorts())

    /** The pinned port, then the rest of the WARP set in their usual order. */
    internal fun orderedPorts(): List<Int> {
        val pinned = _state.value.port
        val ports = _state.value.account?.ports ?: Endpoints.ports
        return listOf(pinned) + ports.filter { it != pinned }
    }

    /**
     * Switches the engine for the next connect. A running tunnel is torn down
     * first: both engines own a VpnService interface, and two at once fight over
     * the single VPN slot the system grants.
     */
    fun setEngine(value: Engine) {
        if (value == _state.value.engine) return
        // ERROR is a stopped state: the last attempt already tore its interface
        // down, so refusing here was exactly the "must restart the app" trap.
        if (_state.value.phase !in setOf(Phase.DOWN, Phase.ERROR)) {
            log("切换引擎前先断开当前隧道", warn = true)
            return
        }
        store.setEngine(value)
        _state.update { it.copy(engine = value) }
        log("引擎切换为「${value.label}」，下次连接生效")
    }

    fun setKernelMode(value: KernelMode) {
        store.setKernelMode(value)
        _state.update { it.copy(kernelMode = value) }
        log("分流预设改为「${value.label}」，下次连接生效")
    }

    fun setProxyPort(port: Int) {
        if (port !in 1024..65535) {
            log("代理端口要在 1024–65535 之间", warn = true)
            return
        }
        store.setProxyPort(port)
        _state.update { it.copy(proxyPort = port) }
        log("本地代理端口改为 $port，下次连接生效")
    }

    fun setAllowLan(value: Boolean) {
        store.setAllowLan(value)
        _state.update { it.copy(allowLan = value) }
        log(if (value) "已允许局域网共享代理（${_state.value.proxyPort}）" else "已关闭局域网共享")
    }

    fun setIpv6(value: Boolean) {
        store.setIpv6(value)
        _state.update { it.copy(ipv6 = value) }
        log(if (value) "IPv6 双栈已开启，下次连接生效" else "已改为仅 IPv4，下次连接生效")
    }

    fun setKernelTransport(value: KernelTransport) {
        store.setTransport(value)
        // The transport decides the engine: WireGuard is the direct library
        // tunnel, everything else needs the core. Asking the user to also flip
        // the engine by hand was a second chance to get it wrong.
        val engine = if (value == KernelTransport.WIREGUARD) Engine.WARP else Engine.KERNEL
        if (engine != store.engine() && _state.value.phase in setOf(Phase.DOWN, Phase.ERROR)) {
            store.setEngine(engine)
        }
        _state.update { it.copy(kernelTransport = value, engine = store.engine()) }
        val path = when (value) {
            KernelTransport.WIREGUARD -> "，走直连"
            KernelTransport.MASQUE_MM -> "，走桥接双层隧道"
            else -> "，走内核"
        }
        log("传输协议改为「${value.label}」$path，下次连接生效")
    }

    fun setCustomDns(value: String) {
        store.setCustomDns(value)
        _state.update { it.copy(customDns = value) }
    }

    fun setPublishDns(value: Boolean) {
        store.setPublishDns(value)
        _state.update { it.copy(publishDns = value) }
        log(if (value) "已向应用下发 DNS" else "不再向应用下发 DNS，由系统解析器接管")
    }

    fun setDnsLeak(value: Boolean) {
        store.setDnsLeak(value)
        _state.update { it.copy(dnsLeak = value) }
        log(if (value) "已拦截隧道内所有 :53 查询" else "已关闭 DNS 拦截，应用可自行选择解析器")
    }

    fun setAppSplit(value: AppSplit) {
        store.setAppSplit(value)
        _state.update { it.copy(appSplit = value) }
        val hint = when {
            value == AppSplit.OFF -> "全部应用走隧道"
            _state.value.splitApps.isEmpty() -> "还没选应用，等同于全部应用"
            else -> "${_state.value.splitApps.size} 个应用"
        }
        log("按应用分流改为「${value.label}」：$hint，下次连接生效")
    }

    fun setSplitApps(value: Set<String>) {
        store.setSplitApps(value)
        _state.update { it.copy(splitApps = value) }
        log("已选 ${value.size} 个应用参与「${_state.value.appSplit.label}」，下次连接生效")
    }

    fun setDirectDomains(raw: String) {
        store.setDirectDomains(raw)
        _state.update { it.copy(directDomains = raw) }
        log("直连域名：${KernelConfig.parseDomains(raw).size} 条")
    }

    fun setProxyDomains(raw: String) {
        store.setProxyDomains(raw)
        _state.update { it.copy(proxyDomains = raw) }
        log("代理域名：${KernelConfig.parseDomains(raw).size} 条")
    }

    fun setAutoBoot(value: Boolean) {
        store.setAutoBoot(value)
        _state.update { it.copy(autoBoot = value) }
        log(if (value) "开机自动连接已开启（需已授权 VPN）" else "开机自动连接已关闭")
    }

    fun setAutoConnect(value: Boolean) {
        store.setAutoConnect(value)
        _state.update { it.copy(autoConnect = value) }
        log(if (value) "启动后自动连接已开启" else "启动后自动连接已关闭")
    }

    fun toggleFavorite(host: String) {
        val next = store.toggleFavorite(host)
        _state.update { it.copy(favorites = next) }
    }

    fun setPort(port: Int) {
        if (port !in 1..65535) {
            log("端口要在 1–65535 之间", warn = true)
            return
        }
        store.setPort(port)
        _state.update { it.copy(port = port) }
        log("端口固定为 $port")
    }

    fun setEndpointRaw(input: String): Boolean {
        val parsed = Endpoints.parseHostPort(input)
        if (parsed == null) {
            log("接入点格式不对，例：162.159.192.1:2408", warn = true)
            return false
        }
        val (host, port) = parsed
        store.setEndpoint(host)
        store.setPort(port)
        _state.update { it.copy(endpointHost = host, port = port) }
        log("接入点改为 $host:$port")
        return true
    }

    /**
     * Times a TCP connect to every endpoint on the pinned port and switches to
     * the fastest one. Runs in parallel: six serial 1.5 s timeouts would look
     * like a hang, six concurrent ones finish in about one timeout.
     */
    fun probe() {
        if (_state.value.probing) return
        _state.update { it.copy(probing = true) }
        viewModelScope.launch {
            val port = _state.value.port
            val hosts = Endpoints.all.map { it.host }.distinct()
            val measured: Map<String, Long?> = coroutineScope {
                hosts.map { host ->
                    async(Dispatchers.IO) { host to Probe.measure(host, port) }
                }.awaitAll().toMap()
            }
            val ranked = Probe.rank(measured, hosts)
            val best = ranked.firstOrNull { measured[it] != null }
            _state.update {
                it.copy(
                    probing = false,
                    latency = measured,
                    endpointHost = best ?: it.endpointHost,
                )
            }
            if (best != null) {
                store.setEndpoint(best)
                log("测速完成，${best} 最快（${Probe.label(measured[best])}），已切换")
            } else {
                log("测速没有可用的接入点，当前网络可能整体不通", warn = true)
            }
        }
    }

    /**
     * Enrols whatever the selected transport still lacks. Returns a user-facing
     * reason when the enrolment failed, so the connect path can stop with a cause
     * instead of starting a core that will never handshake.
     */
    private suspend fun ensureTransportAssets(account: WarpAccount): String? {
        val transport = store.transport()
        return try {
            when (transport) {
                KernelTransport.MASQUE_MM -> {
                    // Two independent enrolments: the outer one carries the
                    // packets, the inner one is what the edge authenticates.
                    if (store.masque() == null) {
                        log("正在注册套娃外层设备…")
                        val outer = withContext(Dispatchers.IO) { MasqueRegistrar.register() }
                        store.setMasque(outer)
                        log("套娃外层已注册 ${outer.accountId.take(8)}…")
                    }
                    if (store.masqueInner() == null) {
                        log("正在注册套娃内层设备…")
                        val inner = withContext(Dispatchers.IO) { MasqueRegistrar.register() }
                        store.setMasqueInner(inner)
                        log("套娃内层已注册 ${inner.accountId.take(8)}…")
                    }
                    null
                }
                KernelTransport.MASQUE, KernelTransport.MASQUE_H2 -> if (store.masque() == null) {
                    log("正在注册 MASQUE 设备…")
                    val masque = withContext(Dispatchers.IO) {
                        MasqueRegistrar.register()
                    }
                    store.setMasque(masque)
                    log("MASQUE 设备已就绪 ${masque.accountId.take(8)}…")
                    null
                } else null
                KernelTransport.GOOL -> if (store.inner() == null) {
                    log("正在注册 GOOL 内层设备…")
                    val inner = withContext(Dispatchers.IO) {
                        WarpRegistrar.register(_state.value.endpointHost)
                    }
                    store.setInner(inner)
                    log("GOOL 内层设备已就绪 ${inner.shortId}…")
                    null
                } else null
                KernelTransport.WIREGUARD, KernelTransport.AWG -> null
            }
        } catch (t: Throwable) {
            "为「${transport.label}」准备设备失败：${humanize(t)}"
        }
    }

    private suspend fun registerIdentity(): WarpAccount? = try {
        val host = _state.value.endpointHost
        val fresh = withContext(Dispatchers.IO) { WarpRegistrar.register(host) }
        store.save(fresh)
        _state.update { s -> s.copy(account = fresh, identities = store.count()) }
        log("已注册 WARP 设备 ${fresh.shortId}…")
        fresh
    } catch (t: Throwable) {
        val message = humanize(t)
        _state.update { it.copy(phase = Phase.ERROR, busy = false, progress = null, error = message) }
        log("注册失败：$message", warn = true)
        null
    }

    /** Feeds an identity in from a pasted wg-quick config or exported JSON. */
    fun importConfig(text: String): Boolean {
        val account = ConfigImport.parse(text)
        if (account == null) {
            log("粘贴的内容不是有效的 wg-quick 配置或导出 JSON", warn = true)
            return false
        }
        store.save(account)
        _state.update { it.copy(account = account, identities = store.count(), error = null) }
        log("已导入身份 ${account.shortId}")
        return true
    }

    fun setEndpoint(host: String) {
        store.setEndpoint(host)
        _state.update { it.copy(endpointHost = host) }
        log("接入点改为 ${Endpoints.byHost(host).label}")
    }

    fun setTheme(mode: ThemeMode) {
        store.setTheme(mode.stored)
        _state.update { it.copy(theme = mode) }
    }

    /** Forgets every local identity; the next connect registers a fresh one. */
    fun reRegister() {
        viewModelScope.launch {
            if (_state.value.phase == Phase.UP) {
                withContext(Dispatchers.IO) { runCatching { backend.down() } }
            }
            store.clear()
            _state.update {
                it.copy(
                    account = null,
                    phase = Phase.DOWN,
                    busy = false,
                    exitIp = null,
                    exitCountry = null,
                    noExit = false,
                    latencyMs = null,
                    startedAt = null,
                    rxBytes = 0,
                    txBytes = 0,
                    rxRate = 0f,
                    txRate = 0f,
                    rxSeries = emptyList(),
                    txSeries = emptyList(),
                    peakRate = 0f,
                    identities = 0,
                    progress = null,
                    connectedPath = null,
                    latency = emptyMap(),
                )
            }
            log("已清除本地身份，下次连接会注册新设备")
        }
    }

    fun logCancelled() {
        _state.update { it.copy(phase = Phase.DOWN, busy = false, error = null) }
        log("未授予 VPN 权限，连接取消")
    }

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList()) }
    }

    // ---------------------------------------------------------------- backend

    private fun onBackendState(backendState: Tunnel.State) {
        // Only the WireGuard engine has a VpnService whose state we own.
        if (activeEngine != Engine.WARP) return
        when (backendState) {
            Tunnel.State.UP -> if (_state.value.phase != Phase.UP && !_state.value.busy) markUp()
            Tunnel.State.DOWN -> if (_state.value.phase == Phase.UP ||
                _state.value.phase == Phase.CONNECTING
            ) {
                markDown("隧道已断开")
            }
            Tunnel.State.TOGGLE -> Unit
        }
    }

    private fun markUp(startedAt: Long? = null) {
        lastStats = null
        lastStatsAt = 0
        _state.update {
            it.copy(
                phase = Phase.UP,
                busy = false,
                startedAt = startedAt ?: System.currentTimeMillis(),
                error = null,
                progress = null,
            )
        }
        log("隧道已建立")
        startTicker()
        fetchExit()
    }

    private fun markDown(note: String) {
        ticker?.cancel()
        ticker = null
        exitJob?.cancel()
        exitJob = null
        lastStats = null
        _state.update {
            it.copy(
                phase = Phase.DOWN,
                busy = false,
                startedAt = null,
                exitIp = null,
                exitCountry = null,
                noExit = false,
                latencyMs = null,
                progress = null,
                connectedPath = null,
                rxRate = 0f,
                txRate = 0f,
                rxSeries = emptyList(),
                txSeries = emptyList(),
                peakRate = 0f,
            )
        }
        log(note)
    }

    /**
     * Counters arrive as totals, so the chart is built from the delta between
     * two reads. Anything longer than four seconds apart is treated as a gap and
     * contributes zero, rather than a spike made of an idle period.
     */
    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (true) {
                val now = System.currentTimeMillis()
                val stats = withContext(Dispatchers.IO) { backend.statistics() }
                if (stats != null) {
                    val previous = lastStats
                    val elapsed = (now - lastStatsAt).coerceAtLeast(1)
                    val rxRate = if (previous == null || elapsed > 4_000) {
                        0f
                    } else {
                        ((stats.first - previous.first).coerceAtLeast(0) * 1000f / elapsed)
                    }
                    val txRate = if (previous == null || elapsed > 4_000) {
                        0f
                    } else {
                        ((stats.second - previous.second).coerceAtLeast(0) * 1000f / elapsed)
                    }
                    lastStats = stats
                    lastStatsAt = now
                    _state.update { s ->
                        s.copy(
                            rxBytes = stats.first,
                            txBytes = stats.second,
                            rxRate = rxRate,
                            txRate = txRate,
                            rxSeries = (s.rxSeries + rxRate).takeLast(SERIES_POINTS),
                            txSeries = (s.txSeries + txRate).takeLast(SERIES_POINTS),
                            peakRate = maxOf(s.peakRate, rxRate, txRate),
                        )
                    }
                }
                delay(1_000)
            }
        }
    }

    /**
     * The exit address is whatever cdn-cgi/trace answers once traffic is
     * tunnelled. In kernel mode the backend asks through its own proxy port; in
     * direct mode this request already leaves through the WireGuard interface.
     * Three tries, because the first request often races the DNS cache flush.
     */
    private fun fetchExit() {
        exitJob?.cancel()
        // The kernel engine keeps this app outside the tunnel, so a *direct*
        // trace is always the carrier, never the tunnel exit. Only the direct
        // WireGuard engine (where the app rides inside the interface) may fall
        // back to a direct request. The nest bridge probes its own egress and
        // publishes it through the state file; [KernelBackend.exitInfo] reads it
        // back like any other kernel transport.
        val directFallback = activeEngine != Engine.KERNEL
        exitJob = viewModelScope.launch {
            val delays = longArrayOf(900, 1_500, 2_000, 2_500, 3_000)
            repeat(delays.size) { round ->
                delay(delays[round])
                val info = withContext(Dispatchers.IO) {
                    backend.exitInfo() ?: if (directFallback) fetchTrace() else null
                }
                if (info != null) {
                    _state.update {
                        it.copy(
                            noExit = false,
                            exitIp = info.ip,
                            exitCountry = info.country,
                            latencyMs = backend.latencyMs() ?: it.latencyMs,
                        )
                    }
                    log("出口 ${info.ip} · ${info.country ?: "?"}")
                    return@launch
                }
            }
            val reason = (backend as? KernelBackend)?.lastExitError()
            val tail = reason?.let { "：$it" } ?: "（网络或 DNS 受限）"
            log("出口信息暂时取不到$tail", warn = true)
        }
    }

    private fun fetchTrace(): ExitInfo? = runCatching {
        val conn = (URL("https://www.cloudflare.com/cdn-cgi/trace").openConnection()
                as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
        }
        val body = try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
        val map = body.lineSequence()
            .mapNotNull { line ->
                val i = line.indexOf('=')
                if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
            }
            .toMap()
        val ip = map["ip"] ?: return null
        ExitInfo(ip, map["loc"])
    }.getOrNull()

    // ------------------------------------------------------------------ logs

    /** Turns the exception zoo into something a user can act on. */
    internal fun humanize(t: Throwable?): String {
        if (t == null) return "未知错误"
        val raw = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
        return when {
            t is UnknownHostException || raw.contains("Unable to resolve host", true) ->
                "无法解析服务器名，DNS 可能被污染；可粘贴已有配置导入身份"
            t is SocketTimeoutException || raw.contains("timed out", true) ->
                "请求超时，这个网络可能屏蔽了该端口"
            raw.contains("HTTP 429") ->
                "注册被限流（HTTP 429），换一个身份或等几分钟再试"
            raw.contains("HTTP ") -> raw
            raw.contains("not authorized", true) || raw.contains("未授权", true) ->
                "系统没有授予 VPN 权限"
            else -> raw
        }
    }

    private fun log(text: String, warn: Boolean = false) {
        val line = LogLine(
            at = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()),
            text = text,
            warn = warn,
        )
        _state.update { s -> s.copy(logs = (s.logs + line).takeLast(300)) }
    }

    override fun onCleared() {
        super.onCleared()
        attemptJob?.cancel()
        ticker?.cancel()
        exitJob?.cancel()
        runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
    }
}

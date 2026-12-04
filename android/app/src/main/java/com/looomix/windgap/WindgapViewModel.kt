package com.looomix.windgap

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.looomix.windgap.core.AccountStore
import com.looomix.windgap.core.ConfigImport
import com.looomix.windgap.core.Endpoints
import com.looomix.windgap.core.Engine
import com.looomix.windgap.core.KernelBackend
import com.looomix.windgap.core.KernelMode
import com.looomix.windgap.core.Paths
import com.looomix.windgap.core.Probe
import com.looomix.windgap.core.TunnelBackend
import com.looomix.windgap.core.TunnelController
import com.looomix.windgap.core.WarpAccount
import com.looomix.windgap.core.WarpRegistrar
import com.wireguard.android.backend.Tunnel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Job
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
    val startedAt: Long? = null,
    val rxBytes: Long = 0,
    val txBytes: Long = 0,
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

        private fun isVpn(network: Network): Boolean =
            connectivity?.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ?: false
    }

    init {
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
        _state.update { it.copy(engineName = backend.engineName) }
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
     * Walks candidate paths: for each port, every endpoint, one handshake probe
     * each. `setState` succeeding only proves the interface came up, so a probe
     * waits for a real handshake before declaring the path good.
     */
    private suspend fun runConnect(keepSession: Boolean = false) {
        val started = if (keepSession) _state.value.startedAt else null
        _state.update {
            it.copy(busy = true, phase = Phase.CONNECTING, error = null, progress = null)
        }
        if (keepSession) runCatching { withContext(Dispatchers.IO) { backend.down() } }

        var account: WarpAccount = _state.value.account ?: registerIdentity() ?: return

        val allPaths = planPaths(_state.value.endpointHost)
        // The kernel owns port fallback inside mihomo; restarting it once per
        // port would tear the interface down ten times for nothing.
        val paths = if (activeEngine == Engine.KERNEL) allPaths.take(1) else allPaths
        val waitMillis = if (activeEngine == Engine.KERNEL) KERNEL_READY_WAIT else WARP_READY_WAIT
        var switchedIdentity = false
        var attempt = 0

        while (attempt < paths.size) {
            val (host, port) = paths[attempt]
            attempt++
            val label = "第 $attempt/${paths.size} 次 · $host:$port"
            _state.update { it.copy(progress = label) }
            log("正在接入 $host:$port")

            val up = runCatching { withContext(Dispatchers.IO) { backend.up(account, host, port) } }
            if (up.isFailure) {
                log("接口未能建立：${humanize(up.exceptionOrNull())}", warn = true)
                runCatching { withContext(Dispatchers.IO) { backend.down() } }
                delay(backoff(attempt))
                continue
            }

            if (awaitHandshake(waitMillis)) {
                store.setLastPath(host, port)
                log("握手成功 · $host:$port")
                _state.update { it.copy(connectedPath = "$host:$port") }
                markUp(started)
                return
            }

            log("$host:$port 没有握手回应", warn = true)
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

        val message = backend.failureReason()
            ?: if (activeEngine == Engine.KERNEL) "内核没有应答，检查 VPN 授权后重试"
            else "端口与接入点都试过了，未建立隧道"
        _state.update { it.copy(phase = Phase.ERROR, busy = false, progress = null, error = message) }
        log(message, warn = true)
    }

    /**
     * Polls until the engine proves it carries traffic. Six seconds is well past
     * one WARP round trip; the kernel gets longer because its first start also
     * parses a config and spins up listeners, and a premature "down" there
     * restarts the whole interface.
     */
    private suspend fun awaitHandshake(waitMillis: Long): Boolean {
        val rounds = (waitMillis / 400).toInt()
        repeat(rounds) {
            delay(400)
            // ready() may hit the core's loopback controller, so it must not run
            // on the main dispatcher.
            val alive = withContext(Dispatchers.IO) { backend.ready() }
            if (alive) return true
            // A hard failure (no consent, config refused) never becomes ready;
            // waiting out the budget would only delay the explanation.
            if (backend.failureReason() != null) return false
        }
        return false
    }

    private companion object {
        const val WARP_READY_WAIT = 6_000L
        const val KERNEL_READY_WAIT = 20_000L
    }

    private fun backoff(attempt: Int): Long = (attempt * 400L).coerceAtMost(2_000L)

    /** Fastest first: the selected endpoint on the pinned port, then widen. */
    internal fun planPaths(selectedHost: String): List<Pair<String, Int>> =
        Paths.plan(selectedHost, store.lastPath(), ports = orderedPorts())

    /** The pinned port, then the rest of the WARP set in their usual order. */
    internal fun orderedPorts(): List<Int> {
        val pinned = _state.value.port
        return listOf(pinned) + Endpoints.ports.filter { it != pinned }
    }

    /**
     * Switches the engine for the next connect. A running tunnel is torn down
     * first: both engines own a VpnService interface, and two at once fight over
     * the single VPN slot the system grants.
     */
    fun setEngine(value: Engine) {
        if (value == _state.value.engine) return
        if (_state.value.phase != Phase.DOWN) {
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
                    startedAt = null,
                    rxBytes = 0,
                    txBytes = 0,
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
        _state.update {
            it.copy(
                phase = Phase.DOWN,
                busy = false,
                startedAt = null,
                exitIp = null,
                exitCountry = null,
                progress = null,
                connectedPath = null,
            )
        }
        log(note)
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (true) {
                val stats = withContext(Dispatchers.IO) { backend.statistics() }
                if (stats != null) {
                    _state.update { it.copy(rxBytes = stats.first, txBytes = stats.second) }
                }
                delay(1_000)
            }
        }
    }

    /** The exit address is whatever cdn-cgi/trace answers once traffic is tunnelled. */
    private fun fetchExit() {
        exitJob?.cancel()
        exitJob = viewModelScope.launch {
            delay(1_200)
            val info = withContext(Dispatchers.IO) { fetchTrace() }
            if (info != null) {
                _state.update { it.copy(exitIp = info.first, exitCountry = info.second) }
                log("出口 ${info.first ?: "?"} · ${info.second ?: "?"}")
            } else {
                log("出口信息暂时取不到（网络或 DNS 受限）", warn = true)
            }
        }
    }

    private fun fetchTrace(): Pair<String?, String?>? = runCatching {
        val conn = (URL("https://www.cloudflare.com/cdn-cgi/trace").openConnection()
                as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val map = body.lineSequence()
            .mapNotNull { line ->
                val i = line.indexOf('=')
                if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
            }
            .toMap()
        map["ip"] to map["loc"]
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

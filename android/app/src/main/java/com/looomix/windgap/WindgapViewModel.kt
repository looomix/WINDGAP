package com.looomix.windgap

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.looomix.windgap.core.AccountStore
import com.looomix.windgap.core.Endpoints
import com.looomix.windgap.core.TunnelController
import com.looomix.windgap.core.WarpAccount
import com.looomix.windgap.core.WarpRegistrar
import com.wireguard.android.backend.Tunnel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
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
)

/**
 * Holds the one tunnel, the registered device and a bounded log ring. Anything
 * that touches the network or the backend runs on IO; the UI only reads [state].
 */
class WindgapViewModel(app: Application) : AndroidViewModel(app) {

    private val store = AccountStore(app)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val tunnel = TunnelController(app) { backendState -> onBackendState(backendState) }

    private var ticker: Job? = null
    private var exitJob: Job? = null

    init {
        val account = store.load()
        _state.update {
            it.copy(
                account = account,
                theme = ThemeMode.of(store.theme()),
                endpointHost = store.endpoint() ?: Endpoints.automatic.host,
            )
        }
        log(if (account == null) "未找到设备身份，首次连接会注册一个新的 WARP 账号" else "已载入本机 WARP 身份")
    }

    // ---------------------------------------------------------------- actions

    fun connect() {
        if (_state.value.busy || _state.value.phase == Phase.UP) return
        _state.update { it.copy(busy = true, phase = Phase.CONNECTING, error = null) }
        viewModelScope.launch {
            try {
                val host = _state.value.endpointHost
                val account = withContext(Dispatchers.IO) {
                    _state.value.account ?: WarpRegistrar.register(host).also { fresh ->
                        store.save(fresh)
                        log("已注册 WARP 设备 ${fresh.accountId.take(8)}…")
                        _state.update { s -> s.copy(account = fresh) }
                    }
                }
                log("正在接入 $host:2408")
                withContext(Dispatchers.IO) { tunnel.up(account, host) }
                markUp()
            } catch (t: Throwable) {
                val message = t.message ?: t.javaClass.simpleName
                _state.update { it.copy(phase = Phase.ERROR, busy = false, error = message) }
                log("连接失败：$message", warn = true)
            }
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            runCatching {
                withContext(Dispatchers.IO) { tunnel.down() }
            }.onFailure { log("断开时出错：${it.message}", warn = true) }
            markDown("已断开")
        }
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

    /** Forgets this device; the next connect registers a fresh one. */
    fun reRegister() {
        viewModelScope.launch {
            if (_state.value.phase == Phase.UP) {
                withContext(Dispatchers.IO) { runCatching { tunnel.down() } }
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
        when (backendState) {
            Tunnel.State.UP -> if (_state.value.phase != Phase.UP) markUp()
            Tunnel.State.DOWN -> if (_state.value.phase == Phase.UP ||
                _state.value.phase == Phase.CONNECTING
            ) {
                markDown("隧道已断开")
            }
            Tunnel.State.TOGGLE -> Unit
        }
    }

    private fun markUp() {
        _state.update {
            it.copy(
                phase = Phase.UP,
                busy = false,
                startedAt = System.currentTimeMillis(),
                error = null,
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
            )
        }
        log(note)
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (true) {
                val stats = withContext(Dispatchers.IO) { tunnel.statistics() }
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
            val info = withContext(Dispatchers.IO) {
                runCatching {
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
            }
            if (info != null) {
                _state.update { it.copy(exitIp = info.first, exitCountry = info.second) }
                log("出口 ${info.first ?: "?"} · ${info.second ?: "?"}")
            } else {
                log("出口信息暂时取不到（网络或 DNS 受限）", warn = true)
            }
        }
    }

    // ------------------------------------------------------------------ logs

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
        ticker?.cancel()
        exitJob?.cancel()
    }
}

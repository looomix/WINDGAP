package com.looomix.windgap.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.looomix.windgap.Phase
import com.looomix.windgap.UiState
import com.looomix.windgap.WindgapViewModel

private val TABS = listOf("首页", "模式", "设置", "日志", "关于")

/**
 * Shell: brand bar, underline tabs, one screen below. The VPN consent round trip
 * lives here because it is the only thing that needs an Activity result; the
 * backend itself never asks, it just throws if consent was never given.
 */
@Composable
fun WindgapApp(state: UiState, vm: WindgapViewModel) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var pendingConnect by remember { mutableStateOf(false) }

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            vm.connect()
        } else {
            vm.logCancelled()
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { pendingConnect = true }

    // The user may have asked for a connection on launch; consent is checked
    // inside the view model so a stale grant does not pop a dialog silently.
    LaunchedEffect(Unit) { vm.maybeAutoConnect() }

    LaunchedEffect(pendingConnect) {
        if (!pendingConnect) return@LaunchedEffect
        pendingConnect = false
        val intent: Intent? = VpnService.prepare(ctx)
        if (intent == null) vm.connect() else consentLauncher.launch(intent)
    }

    val toggle: () -> Unit = {
        when (state.phase) {
            Phase.UP -> vm.disconnect()
            Phase.CONNECTING -> Unit
            else -> {
                val needsNotif = Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(
                        ctx,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED
                if (needsNotif) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    pendingConnect = true
                }
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // ---- brand bar -----------------------------------------------------
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BrandMark(size = 24)
            Spacer(Modifier.width(9.dp))
            Text(
                "WINDGAP",
                style = MaterialTheme.typography.titleLarge,
                color = p.ink,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.6.sp,
            )
            Spacer(Modifier.width(8.dp))
            Text("风隙", style = MaterialTheme.typography.bodyMedium, color = p.faint)
            Spacer(Modifier.weight(1f))
            Text(
                text = when (state.phase) {
                    Phase.UP -> "已连通"
                    Phase.CONNECTING -> "接入中"
                    Phase.ERROR -> "异常"
                    Phase.DOWN -> "未连接"
                },
                style = MaterialTheme.typography.bodySmall,
                color = when (state.phase) {
                    Phase.UP -> p.accent
                    Phase.ERROR -> p.warn
                    else -> p.faint
                },
            )
        }

        TabBar(TABS, tab) { tab = it }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(p.line),
        )

        Box(Modifier.fillMaxSize()) {
            when (tab) {
                0 -> HomeScreen(
                    state = state,
                    onToggle = toggle,
                    onTransport = vm::setKernelTransport,
                )
                1 -> ModeScreen(
                    state = state,
                    onPick = vm::setEndpoint,
                    onProbe = vm::probe,
                    onEngine = vm::setEngine,
                    onKernelMode = vm::setKernelMode,
                    onFavorite = vm::toggleFavorite,
                )
                2 -> SettingsScreen(
                    state = state,
                    onTheme = vm::setTheme,
                    onReRegister = vm::reRegister,
                    onClearLogs = vm::clearLogs,
                    onImport = vm::importConfig,
                    onProbe = vm::probe,
                    onManual = vm::setEndpointRaw,
                    onKernelMode = vm::setKernelMode,
                    onProxyPort = vm::setProxyPort,
                    onAllowLan = vm::setAllowLan,
                    onIpv6 = vm::setIpv6,
                    onDirectDomains = vm::setDirectDomains,
                    onProxyDomains = vm::setProxyDomains,
                    onKernelTransport = vm::setKernelTransport,
                    onKernelLog = { vm.pullKernelLog() },
                    onCustomDns = vm::setCustomDns,
                    onPublishDns = vm::setPublishDns,
                    onDnsLeak = vm::setDnsLeak,
                    onAppSplit = vm::setAppSplit,
                    onSplitApps = vm::setSplitApps,
                    onAutoBoot = vm::setAutoBoot,
                    onAutoConnect = vm::setAutoConnect,
                )
                3 -> LogsScreen(
                    state = state,
                    onClear = vm::clearLogs,
                    onKernelLog = { vm.pullKernelLog() },
                )
                else -> AboutScreen(
                    state = state,
                    onDiagnostics = {
                        val clip = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clip.setPrimaryClip(ClipData.newPlainText("WINDGAP diag", diagnostics(state)))
                    },
                )
            }
        }
    }
}

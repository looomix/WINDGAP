package com.looomix.windgap.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.looomix.windgap.BuildConfig
import com.looomix.windgap.Phase
import com.looomix.windgap.ThemeMode
import com.looomix.windgap.UiState
import com.looomix.windgap.core.Endpoints
import com.looomix.windgap.core.Engine
import com.looomix.windgap.core.KernelMode
import com.looomix.windgap.core.Probe

@Composable
fun SettingsScreen(
    state: UiState,
    onEndpoint: (String) -> Unit,
    onTheme: (ThemeMode) -> Unit,
    onReRegister: () -> Unit,
    onClearLogs: () -> Unit,
    onImport: (String) -> Boolean,
    onProbe: () -> Unit,
    onManual: (String) -> Boolean,
    onEngine: (Engine) -> Unit,
    onKernelMode: (KernelMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    var confirmReset by remember { mutableStateOf(false) }
    var importOpen by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf("") }
    var manualOpen by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf("") }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard("接入点") {
            Endpoints.all.forEach { endpoint ->
                val on = endpoint.host == state.endpointHost
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(3.dp))
                        .clickable { onEndpoint(endpoint.host) }
                        .background(if (on) p.accentSoft else Color.Transparent)
                        .padding(vertical = 10.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(9.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (on) p.accent else Color.Transparent)
                            .border(1.dp, if (on) p.accent else p.line, RoundedCornerShape(5.dp)),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        endpoint.label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = p.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        Probe.label(state.latency[endpoint.host]),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.latency[endpoint.host] != null) p.dim else p.faint,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(endpoint.host, style = MaterialTheme.typography.bodySmall, color = p.faint)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(
                    if (state.probing) "测速中…" else "测速并选最快",
                    warn = false,
                ) { if (!state.probing) onProbe() }
                OutlineButton("手动指定", warn = false) {
                    manual = "${state.endpointHost}:${state.port}"
                    manualOpen = true
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "换接入点会在下次连接时生效；已连接时先断开。" +
                    "当前端口 ${state.port}，测速只测这个端口，不建立隧道。",
                style = MaterialTheme.typography.bodySmall,
                color = p.faint,
            )
        }

        SectionCard("隧道引擎") {
            Segmented(
                options = Engine.entries.map { it.stored to it.label },
                selected = state.engine.stored,
                onSelect = { onEngine(Engine.of(it)) },
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (state.engine == Engine.KERNEL) {
                    "内核模式由内置 mihomo 接管：分流规则、fake-ip DNS 与多协议都可用；" +
                        "实验性，遇到问题请切回 WARP 直连。"
                } else {
                    "WARP 直连走官方 WireGuard 库，最省电也最稳；内核模式功能更多但更重。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = p.faint,
            )
            if (state.engine == Engine.KERNEL) {
                Spacer(Modifier.height(12.dp))
                Segmented(
                    options = KernelMode.entries.map { it.stored to it.label },
                    selected = state.kernelMode.stored,
                    onSelect = { onKernelMode(KernelMode.of(it)) },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "「绕过大陆」按 GEOIP 把境内地址直连，其余走 WARP；局域网与私有网段两种预设都不走隧道。",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.faint,
                )
            }
        }

        SectionCard("外观") {
            Segmented(
                options = listOf(
                    ThemeMode.LIGHT.stored to "浅色",
                    ThemeMode.DARK.stored to "深色",
                    ThemeMode.SYSTEM.stored to "跟随系统",
                ),
                selected = state.theme.stored,
                onSelect = { onTheme(ThemeMode.of(it)) },
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "浅色为「纸感」、深色为「玄武」，与桌面版同一套配色。",
                style = MaterialTheme.typography.bodySmall,
                color = p.faint,
            )
        }

        SectionCard("设备") {
            KeyValue("账号", state.account?.shortId ?: "尚未注册")
            Spacer(Modifier.height(10.dp))
            KeyValue("本机身份数", "${state.identities}")
            Spacer(Modifier.height(10.dp))
            KeyValue("本机公钥", state.account?.publicKey?.take(16)?.plus("…") ?: "—")
            Spacer(Modifier.height(10.dp))
            KeyValue(
                "状态",
                when (state.phase) {
                    Phase.UP -> "隧道已建立"
                    Phase.CONNECTING -> "正在接入"
                    Phase.ERROR -> "错误：${state.error ?: "未知"}"
                    Phase.DOWN -> "空闲"
                },
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("导入配置", warn = false) {
                    paste = ""
                    importOpen = true
                }
                OutlineButton("重新注册设备", warn = true) { confirmReset = true }
                OutlineButton("复制诊断", warn = false) {
                    val diag = buildString {
                        appendLine("WINDGAP Android ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                        appendLine("abi=${Build.SUPPORTED_ABIS.firstOrNull() ?: "-"} sdk=${Build.VERSION.SDK_INT}")
                        appendLine("phase=${state.phase} endpoint=${state.endpointHost} identities=${state.identities}")
                        appendLine("exit=${state.exitIp ?: "-"} loc=${state.exitCountry ?: "-"}")
                        appendLine("rx=${state.rxBytes} tx=${state.txBytes}")
                        appendLine("account=${state.account?.accountId ?: "-"}")
                        appendLine("--- log ---")
                        state.logs.forEach { appendLine("${it.at} ${it.text}") }
                    }
                    val clip = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clip.setPrimaryClip(ClipData.newPlainText("WINDGAP diag", diag))
                }
            }
        }

        SectionCard("关于") {
            KeyValue("版本", BuildConfig.VERSION_NAME)
            Spacer(Modifier.height(10.dp))
            KeyValue("隧道后端", state.engineName.ifBlank { "尚未连接" })
            Spacer(Modifier.height(10.dp))
            Text(
                "WINDGAP 风隙 · GPL-3.0。界面与桌面版共用一套设计语言；" +
                    "WARP 设备由 Cloudflare 注册接口签发，不经过任何第三方服务器。",
                style = MaterialTheme.typography.bodySmall,
                color = p.dim,
            )
            Spacer(Modifier.height(10.dp))
            OutlineButton("清空日志", warn = false, onClick = onClearLogs)
        }

        Spacer(Modifier.height(8.dp))
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("重新注册设备？") },
            text = {
                Text("本机的 WARP 身份会被丢弃，下次连接时向 Cloudflare 申请一个新设备。已建立的隧道会断开。")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    onReRegister()
                }) { Text("重新注册") }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text("取消") }
            },
        )
    }

    if (manualOpen) {
        AlertDialog(
            onDismissRequest = { manualOpen = false },
            title = { Text("手动指定接入点") },
            text = {
                Column {
                    Text(
                        "填 host:port，例如 162.159.192.1:2408；只填 host 则端口按当前值。",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.dim,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = manual,
                        onValueChange = { manual = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.accent,
                            unfocusedBorderColor = p.line,
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (onManual(manual)) manualOpen = false
                }) { Text("使用") }
            },
            dismissButton = {
                TextButton(onClick = { manualOpen = false }) { Text("取消") }
            },
        )
    }

    if (importOpen) {
        AlertDialog(
            onDismissRequest = { importOpen = false },
            title = { Text("导入配置") },
            text = {
                Column {
                    Text(
                        "粘贴 wg-quick 配置（[Interface] / [Peer] 段）或桌面版导出的 JSON。",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.dim,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = paste,
                        onValueChange = { paste = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        placeholder = { Text("[Interface]\nPrivateKey = …", style = MaterialTheme.typography.bodySmall) },
                        textStyle = MaterialTheme.typography.bodySmall,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.accent,
                            unfocusedBorderColor = p.line,
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (onImport(paste)) importOpen = false
                }) { Text("导入") }
            },
            dismissButton = {
                TextButton(onClick = { importOpen = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun OutlineButton(label: String, warn: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier
            .clip(RoundedCornerShape(3.dp))
            .border(1.dp, if (warn) p.warn else p.line, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = if (warn) p.warn else p.chipText,
        )
    }
}

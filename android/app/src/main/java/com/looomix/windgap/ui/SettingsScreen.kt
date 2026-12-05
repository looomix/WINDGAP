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
import com.looomix.windgap.core.AppSplit
import com.looomix.windgap.core.Endpoints
import com.looomix.windgap.core.Engine
import com.looomix.windgap.core.KernelMode
import com.looomix.windgap.core.KernelTransport
import com.looomix.windgap.core.Probe

@Composable
fun SettingsScreen(
    state: UiState,
    onTheme: (ThemeMode) -> Unit,
    onReRegister: () -> Unit,
    onClearLogs: () -> Unit,
    onImport: (String) -> Boolean,
    onProbe: () -> Unit,
    onManual: (String) -> Boolean,
    onKernelMode: (KernelMode) -> Unit,
    onProxyPort: (Int) -> Unit,
    onAllowLan: (Boolean) -> Unit,
    onIpv6: (Boolean) -> Unit,
    onDirectDomains: (String) -> Unit,
    onProxyDomains: (String) -> Unit,
    onKernelTransport: (KernelTransport) -> Unit,
    onKernelLog: () -> Unit = {},
    onCustomDns: (String) -> Unit = {},
    onPublishDns: (Boolean) -> Unit = {},
    onDnsLeak: (Boolean) -> Unit = {},
    onAppSplit: (AppSplit) -> Unit,
    onSplitApps: (Set<String>) -> Unit,
    onAutoBoot: (Boolean) -> Unit,
    onAutoConnect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    var confirmReset by remember { mutableStateOf(false) }
    var importOpen by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf("") }
    var manualOpen by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf("") }
    var portOpen by remember { mutableStateOf(false) }
    var portText by remember { mutableStateOf("") }
    var directOpen by remember { mutableStateOf(false) }
    var directText by remember { mutableStateOf("") }
    var proxyOpen by remember { mutableStateOf(false) }
    var proxyText by remember { mutableStateOf("") }
    var appsOpen by remember { mutableStateOf(false) }
    var dnsOpen by remember { mutableStateOf(false) }
    var dnsText by remember { mutableStateOf("") }

    val kernel = state.engine == Engine.KERNEL

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ---- connection and takeover ---------------------------------------
        SectionCard("连接与接管") {
            ValueRow(
                label = "隧道引擎",
                value = state.engine.label,
                hint = "在「模式」页切换；内核模式才有下面的端口与分流",
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
            ValueRow(
                label = "本地代理端口",
                value = "${state.proxyPort}",
                hint = "HTTP 与 SOCKS5 同端口，只在内核模式生效",
                onClick = {
                    portText = state.proxyPort.toString()
                    portOpen = true
                },
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
            SwitchRow(
                label = "允许局域网访问（局域网共享）",
                hint = "开启后其它设备可用本机 IP:${state.proxyPort} 作为代理",
                checked = state.allowLan,
                enabled = kernel,
                onChange = onAllowLan,
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
            SwitchRow(
                label = "IPv6 双栈",
                hint = "仅 IPv4 更稳；部分运营商对 WARP 的 v6 直接丢包",
                checked = state.ipv6,
                enabled = kernel,
                onChange = onIpv6,
            )
            if (!kernel) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "WARP 直连由官方库接管接口，以上三项不参与；切到内核模式后生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.faint,
                )
            }
        }

        // ---- DNS and egress -------------------------------------------------
        SectionCard("DNS 与出口") {
            ValueRow(
                label = "自定义 DNS",
                value = state.customDns.ifBlank { "1.1.1.1, 1.0.0.1" },
                hint = "逗号分隔，只在「下发 DNS」开启时交给应用",
                onClick = {
                    dnsText = state.customDns
                    dnsOpen = true
                },
            )
            SwitchRow(
                label = "下发 DNS",
                hint = "关掉后隧道不再向应用推送解析器，改用系统 DNS",
                checked = state.publishDns,
                onChange = onPublishDns,
            )
            SwitchRow(
                label = "防止 DNS 泄露",
                hint = "拦截隧道内所有 :53（含 TCP），应用写死的解析器也走隧道",
                checked = state.dnsLeak,
                onChange = onDnsLeak,
            )
            Text(
                "出口由 WARP 的 anycast 决定，本版不支持指定国家；这里只有解析器与泄露控制。",
                style = MaterialTheme.typography.bodySmall,
                color = p.faint,
            )
        }

        // ---- routing -------------------------------------------------------
        SectionCard("分流规则") {
            Segmented(
                options = KernelMode.entries.map { it.stored to it.label },
                selected = state.kernelMode.stored,
                onSelect = { onKernelMode(KernelMode.of(it)) },
            )
            Spacer(Modifier.height(10.dp))
            ValueRow(
                label = "直连域名",
                value = if (state.directDomains.isBlank()) "未设置" else "${countOf(state.directDomains)} 条",
                hint = "域名后缀，逗号分隔，如 company.com, nas.lan",
                onClick = {
                    directText = state.directDomains
                    directOpen = true
                },
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
            ValueRow(
                label = "代理域名",
                value = if (state.proxyDomains.isBlank()) "未设置" else "${countOf(state.proxyDomains)} 条",
                hint = "强制走隧道的域名后缀，优先于直连列表之前的规则",
                onClick = {
                    proxyText = state.proxyDomains
                    proxyOpen = true
                },
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "局域网与私有网段在任何预设下都直连。内核不带离线 geo 库，" +
                    "「绕过大陆」按 .cn 后缀判断，避免首次启动下载 12 MB 数据库。",
                style = MaterialTheme.typography.bodySmall,
                color = p.faint,
            )
        }

        // ---- endpoint ------------------------------------------------------
        SectionCard("按应用分流") {
            Segmented(
                options = AppSplit.entries.map { it.stored to it.label },
                selected = state.appSplit.stored,
                onSelect = { onAppSplit(AppSplit.of(it)) },
            )
            Spacer(Modifier.height(10.dp))
            ValueRow(
                label = "应用列表",
                value = if (state.appSplit == AppSplit.OFF) "不限制" else "${state.splitApps.size} 个应用",
                hint = when {
                    state.appSplit == AppSplit.OFF -> "所有应用都走隧道；选中后可选白名单或黑名单"
                    state.splitApps.isEmpty() -> "未选任何应用时等同于不限制"
                    else -> "改完下次连接生效"
                },
                onClick = if (state.appSplit == AppSplit.OFF) null else ({ appsOpen = true }),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "分流由系统 VPN 接口在进隧道前完成，和内核里的域名规则互不影响；系统应用默认不列出。",
                style = MaterialTheme.typography.bodySmall,
                color = p.faint,
            )
        }

        SectionCard("接入点") {
            Endpoints.all.forEach { endpoint ->
                val on = endpoint.host == state.endpointHost
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(3.dp))
                        .clickable { /* selected from 模式 */ }
                        .background(if (on) p.accentSoft else Color.Transparent)
                        .padding(vertical = 8.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .height(9.dp)
                            .width(9.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (on) p.accent else Color.Transparent)
                            .border(1.dp, if (on) p.accent else p.line, RoundedCornerShape(5.dp)),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        endpoint.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (on) p.ink else p.dim,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    Text(
                        Probe.label(state.latency[endpoint.host]),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.latency[endpoint.host] != null) p.dim else p.faint,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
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

        // ---- egress and startup -------------------------------------------
        SectionCard("出口与启动") {
            SwitchRow(
                label = "开机自动连接",
                hint = if (kernel) {
                    "重启后直接拉起内核；需要 VPN 授权仍然有效"
                } else {
                    "仅内核模式支持开机直接拉起，直连模式请从应用内连接"
                },
                checked = state.autoBoot,
                enabled = kernel,
                onChange = onAutoBoot,
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
            SwitchRow(
                label = "启动后自动连接",
                hint = "打开应用时若已授权，立即接入上次的节点",
                checked = state.autoConnect,
                onChange = onAutoConnect,
            )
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
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("复制诊断", warn = false) {
                    val clip = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clip.setPrimaryClip(ClipData.newPlainText("WINDGAP diag", diagnostics(state)))
                }
                OutlineButton("清空日志", warn = false, onClick = onClearLogs)
            }
        }

        if (appsOpen) {
            AppPickerDialog(
                selected = state.splitApps,
                onConfirm = {
                    onSplitApps(it)
                    appsOpen = false
                },
                onDismiss = { appsOpen = false },
            )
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

    if (dnsOpen) {
        TextDialog(
            title = "自定义 DNS",
            initial = dnsText,
            hint = "例：223.5.5.5, 1.1.1.1",
            onDismiss = { dnsOpen = false },
            onConfirm = { value ->
                dnsOpen = false
                onCustomDns(value)
            },
        )
    }

    if (portOpen) {
        AlertDialog(
            onDismissRequest = { portOpen = false },
            title = { Text("本地代理端口") },
            text = {
                Column {
                    Text(
                        "1024–65535。改完下次连接生效；如果开了局域网共享，其它设备也要改。",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.dim,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter { c -> c.isDigit() }.take(5) },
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
                    val value = portText.toIntOrNull()
                    if (value != null) {
                        onProxyPort(value)
                        portOpen = false
                    }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { portOpen = false }) { Text("取消") }
            },
        )
    }

    if (directOpen) {
        DomainDialog(
            title = "直连域名",
            hint = "逗号或换行分隔，例如 company.com, nas.lan。这些后缀永远不走隧道。",
            value = directText,
            onValueChange = { directText = it },
            onConfirm = {
                onDirectDomains(directText)
                directOpen = false
            },
            onDismiss = { directOpen = false },
        )
    }

    if (proxyOpen) {
        DomainDialog(
            title = "代理域名",
            hint = "逗号或换行分隔。命中的域名强制走隧道，适合被墙的自有服务。",
            value = proxyText,
            onValueChange = { proxyText = it },
            onConfirm = {
                onProxyDomains(proxyText)
                proxyOpen = false
            },
            onDismiss = { proxyOpen = false },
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
private fun AppPickerDialog(
    selected: Set<String>,
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(selected) }
    val apps = remember {
        runCatching {
            val pm = ctx.packageManager
            pm.getInstalledApplications(0)
                .asSequence()
                .filter { it.packageName != ctx.packageName }
                .map { AppEntry(it.packageName, pm.getApplicationLabel(it).toString()) }
                .sortedBy { it.label.lowercase() }
                .toList()
        }.getOrDefault(emptyList())
    }
    val shown = apps.filter { query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择应用（${picked.size}）") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("搜索应用名或包名") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.accent,
                        unfocusedBorderColor = p.line,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (shown.isEmpty()) {
                        Text("没有匹配的应用", style = MaterialTheme.typography.bodySmall, color = p.faint)
                    }
                    shown.forEach { app ->
                        val on = app.pkg in picked
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    picked = if (on) picked - app.pkg else picked + app.pkg
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .width(18.dp)
                                    .height(18.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(if (on) p.accent else Color.Transparent)
                                    .border(1.dp, if (on) p.accent else p.line, RoundedCornerShape(2.dp)),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(app.label, style = MaterialTheme.typography.bodyMedium, color = p.ink)
                                Text(app.pkg, style = MaterialTheme.typography.bodySmall, color = p.faint)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(picked) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private data class AppEntry(val pkg: String, val label: String)

@Composable
private fun DomainDialog(
    title: String,
    hint: String,
    value: String,
    onValueChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = p.dim)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                    textStyle = MaterialTheme.typography.bodySmall,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.accent,
                        unfocusedBorderColor = p.line,
                    ),
                )
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun countOf(raw: String): Int =
    raw.split(',', '\n', ' ').count { it.isNotBlank() }

/** Single-line text prompt used by the DNS row. */
@Composable
private fun TextDialog(
    title: String,
    initial: String,
    hint: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val p = LocalPalette.current
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = p.dim)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.accent,
                        unfocusedBorderColor = p.line,
                    ),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

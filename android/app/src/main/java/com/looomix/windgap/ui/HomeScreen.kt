package com.looomix.windgap.ui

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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.looomix.windgap.Phase
import com.looomix.windgap.UiState
import com.looomix.windgap.core.Endpoints
import com.looomix.windgap.core.Engine
import com.looomix.windgap.core.KernelTransport
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    state: UiState,
    onToggle: () -> Unit,
    onTransport: (KernelTransport) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.startedAt) {
        while (state.startedAt != null) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val elapsed = state.startedAt?.let { ((now - it) / 1000).coerceAtLeast(0) } ?: 0L

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ---- hero: the key, plus what it currently means -------------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            ConnectKey(phase = state.phase, onClick = onToggle)
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = when (state.phase) {
                        Phase.UP -> "已连通"
                        Phase.CONNECTING -> "接入中"
                        Phase.ERROR -> "连接失败"
                        Phase.DOWN -> "待连接"
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    color = if (state.phase == Phase.ERROR) p.warn else p.ink,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when (state.phase) {
                        Phase.UP -> Endpoints.clock(elapsed)
                        Phase.CONNECTING -> state.progress ?: "正在与 WARP 交换密钥"
                        Phase.ERROR -> state.error ?: "未知错误"
                        Phase.DOWN -> "点左侧键或下方按钮接入"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = p.dim,
                )
                Spacer(Modifier.height(10.dp))
                ExitChip(state)
            }
        }

        // ---- primary action ------------------------------------------------
        Box(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(if (state.phase == Phase.UP) p.chip else p.accent)
                .border(
                    1.dp,
                    if (state.phase == Phase.UP) p.line else p.accent,
                    RoundedCornerShape(3.dp),
                )
                .clickable(enabled = !state.busy, onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = when {
                    state.busy && state.phase != Phase.UP -> "处理中…"
                    state.phase == Phase.UP -> "断开连接"
                    else -> "连接"
                },
                style = MaterialTheme.typography.labelLarge,
                color = if (state.phase == Phase.UP) p.chipText else p.onAccent,
            )
        }

        // ---- transport, one line: pick here, the engine follows ------------
        TransportPicker(state, onTransport)

        // ---- the three numbers the desktop puts across the top -------------
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard(
                label = "出口 IP",
                value = state.exitIp ?: "—",
                modifier = Modifier.weight(1.5f),
                accent = state.phase == Phase.UP,
            )
            StatCard(
                label = "国家/地区",
                value = state.exitCountry ?: "—",
                modifier = Modifier.weight(1f),
            )
            StatCard(
                label = "延迟",
                value = state.latencyMs?.let { "$it ms" } ?: "—",
                modifier = Modifier.weight(1f),
            )
        }

        SectionCard("本次会话") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KeyValue("时长", if (state.phase == Phase.UP) Endpoints.clock(elapsed) else "—", Modifier.weight(1f))
                KeyValue("出口地址", state.exitIp ?: "—", Modifier.weight(1.5f))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KeyValue("位置", state.exitCountry ?: "—", Modifier.weight(1f))
                KeyValue(
                    "隧道",
                    when {
                        state.connectedPath != null -> "${state.transport} · ${state.connectedPath}"
                        state.phase == Phase.UP -> state.transport
                        else -> state.engineName.ifBlank { "—" }
                    },
                    Modifier.weight(1.5f),
                )
            }
        }

        SectionCard("实时流量") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LegendDot(p.accent, "下载 ${Endpoints.rate(state.rxRate)}")
                Spacer(Modifier.width(14.dp))
                LegendDot(p.warn, "上传 ${Endpoints.rate(state.txRate)}")
            }
            Spacer(Modifier.height(10.dp))
            TrafficChart(state.rxSeries, state.txSeries, state.peakRate)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KeyValue("本次下行", Endpoints.bytes(state.rxBytes), Modifier.weight(1f))
                KeyValue("本次上行", Endpoints.bytes(state.txBytes), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "累计 ${Endpoints.bytes(state.rxBytes + state.txBytes)} · 峰值 ${Endpoints.rate(state.peakRate)}",
                style = MaterialTheme.typography.bodySmall,
                color = p.faint,
            )
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(7.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(color),
        )
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = p.dim)
    }
}

/**
 * The six Cloudflare transports in one row. Picking one is also an engine
 * decision -- WireGuard is the direct library tunnel, everything else needs the
 * core -- so the note under the row says which way the next connect will go.
 * A full matrix with per-row availability notes took a third of the screen to
 * say what one dropdown says in a line.
 */
@Composable
private fun TransportPicker(state: UiState, onPick: (KernelTransport) -> Unit) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    val current = state.kernelTransport
    val rows = listOf(
        KernelTransport.WIREGUARD to "直连 · 最省电",
        KernelTransport.AWG to "内核 · 抗识别",
        KernelTransport.GOOL to "内核 · 两跳套娃",
        KernelTransport.MASQUE to "内核 · HTTP/3 证书",
        KernelTransport.MASQUE_H2 to "内核 · TCP，抗封 UDP",
        KernelTransport.MASQUE_MM to "桥接 · 隧道套隧道",
    )
    val pending = emptyList<Pair<String, String>>()

    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(p.card)
                .border(1.dp, p.line, CardShape)
                .clickable { open = true }
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(3.dp, 12.dp).background(p.accent))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("传输协议", style = MaterialTheme.typography.bodySmall, color = p.faint)
                Spacer(Modifier.height(2.dp))
                Text(current.label, style = MaterialTheme.typography.titleMedium, color = p.ink)
            }
            Text(
                when (current) {
                    KernelTransport.WIREGUARD -> "直连"
                    KernelTransport.MASQUE_MM -> "桥接"
                    else -> "内核"
                },
                style = MaterialTheme.typography.bodySmall,
                color = p.accent,
            )
            Spacer(Modifier.width(8.dp))
            Text(if (open) "▴" else "▾", style = MaterialTheme.typography.bodyMedium, color = p.faint)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            rows.forEach { (transport, note) ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                transport.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (transport == current) p.accent else p.ink,
                            )
                            Text(note, style = MaterialTheme.typography.bodySmall, color = p.faint)
                        }
                    },
                    trailingIcon = {
                        if (transport == current) Text("●", color = p.accent, fontSize = 10.sp)
                    },
                    onClick = {
                        open = false
                        onPick(transport)
                    },
                )
            }
            pending.forEach { (name, note) ->
                DropdownMenuItem(
                    enabled = false,
                    text = {
                        Column {
                            Text(name, style = MaterialTheme.typography.bodyLarge, color = p.dim)
                            Text(note, style = MaterialTheme.typography.bodySmall, color = p.faint)
                        }
                    },
                    onClick = {},
                )
            }
        }
    }
}

@Composable
private fun ExitChip(state: UiState) {
    val p = LocalPalette.current
    val text = when {
        state.phase == Phase.UP && state.exitIp != null ->
            "${state.exitIp}${state.exitCountry?.let { " · $it" } ?: ""}"
        state.phase == Phase.UP && state.noExit -> "双层隧道 · 不显示出口"
        state.phase == Phase.UP -> "正在确认出口…"
        else -> "未接入"
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (state.phase == Phase.UP) p.accent else p.faint,
        fontWeight = if (state.phase == Phase.UP) FontWeight.Medium else FontWeight.Normal,
    )
}

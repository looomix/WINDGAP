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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import com.looomix.windgap.core.Probe
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    state: UiState,
    onToggle: () -> Unit,
    onPickEndpoint: (String) -> Unit,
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

        SectionCard("本次会话") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KeyValue("时长", if (state.phase == Phase.UP) Endpoints.clock(elapsed) else "—", Modifier.weight(1f))
                KeyValue("出口地址", state.exitIp ?: "—", Modifier.weight(1.4f))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KeyValue("位置", state.exitCountry ?: "—", Modifier.weight(1f))
                KeyValue(
                    "隧道",
                    state.connectedPath?.let { "WireGuard · $it" } ?: "WireGuard",
                    Modifier.weight(1.4f),
                )
            }
        }

        SectionCard("流量") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KeyValue("下行", Endpoints.bytes(state.rxBytes), Modifier.weight(1f))
                KeyValue("上行", Endpoints.bytes(state.txBytes), Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            val total = (state.rxBytes + state.txBytes).coerceAtLeast(1)
            val ratio = (state.rxBytes.toFloat() / total).coerceIn(0.02f, 0.98f)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(p.chip),
            ) {
                Box(
                    Modifier
                        .weight(ratio)
                        .fillMaxSize()
                        .background(p.accent),
                )
                Box(
                    Modifier
                        .weight(1f - ratio)
                        .fillMaxSize()
                        .background(p.warn),
                )
            }
        }

        SectionCard("接入点") {
            Endpoints.all.forEach { endpoint ->
                val on = endpoint.host == state.endpointHost
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(3.dp))
                        .clickable { onPickEndpoint(endpoint.host) }
                        .padding(vertical = 9.dp, horizontal = 2.dp),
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
                        color = if (on) p.ink else p.dim,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        Probe.label(state.latency[endpoint.host]),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.latency[endpoint.host] != null) p.dim else p.faint,
                        fontSize = 11.sp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        endpoint.host,
                        style = MaterialTheme.typography.bodySmall,
                        color = p.faint,
                        fontSize = 11.sp,
                    )
                }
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

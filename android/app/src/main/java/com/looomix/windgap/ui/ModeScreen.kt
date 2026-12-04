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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.looomix.windgap.Phase
import com.looomix.windgap.UiState
import com.looomix.windgap.core.Endpoints
import com.looomix.windgap.core.Engine
import com.looomix.windgap.core.KernelMode
import com.looomix.windgap.core.Probe

/**
 * The desktop "模式" page: which tunnel, which node, and what each node costs.
 * Everything here is live — the list is the same ingress set the connect sweep
 * uses, the latency column is a real TCP round trip, and the star is persisted.
 */
@Composable
fun ModeScreen(
    state: UiState,
    onPick: (String) -> Unit,
    onProbe: () -> Unit,
    onEngine: (Engine) -> Unit,
    onKernelMode: (KernelMode) -> Unit,
    onFavorite: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    var query by remember { mutableStateOf("") }

    val nodes = Endpoints.all
        .filter { it.host.isNotBlank() }
        .filter { node ->
            query.isBlank() ||
                node.label.contains(query, true) ||
                node.host.contains(query, true) ||
                Endpoints.byHost(node.host).label.contains(query, true)
        }
    // Favourites first, then measured nodes, then the rest: the list a user
    // scrolls most is the one that starts with what already works.
    val ordered = nodes.sortedWith(
        compareBy(
            { it.host !in state.favorites },
            { state.latency[it.host] == null },
            { state.latency[it.host] ?: Long.MAX_VALUE },
        ),
    )
    val measured = Endpoints.all.count { state.latency[it.host] != null }
    val best = state.latency[state.endpointHost]

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard("连接模式") {
            Segmented(
                options = Engine.entries.map { it.stored to it.label },
                selected = state.engine.stored,
                onSelect = { onEngine(Engine.of(it)) },
            )
            Spacer(Modifier.height(8.dp))
            Text(
                state.engine.blurb,
                style = MaterialTheme.typography.bodySmall,
                color = p.faint,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("WireGuard", on = true)
                Chip("多端口", on = state.engine == Engine.KERNEL)
                Chip("分流", on = state.engine == Engine.KERNEL)
                Chip("fake-ip", on = state.engine == Engine.KERNEL)
            }
            if (state.engine == Engine.KERNEL) {
                Spacer(Modifier.height(12.dp))
                Segmented(
                    options = KernelMode.entries.map { it.stored to it.label },
                    selected = state.kernelMode.stored,
                    onSelect = { onKernelMode(KernelMode.of(it)) },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "「绕过大陆」按 .cn 域名直连；内核不带离线 geo 库，所以不做 IP 段判断。" +
                        "「自定义」在设置页填直连/代理域名。",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.faint,
                )
            }
            if (state.phase != Phase.DOWN) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "当前有会话在运行，改动会在下次连接生效；切换引擎需先断开。",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.warn,
                )
            }
        }

        SectionCard("当前节点") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(p.accentSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (state.favorites.contains(state.endpointHost)) "★" else "◎",
                        style = MaterialTheme.typography.bodyLarge,
                        color = p.accent,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        Endpoints.byHost(state.endpointHost).label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = p.ink,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${state.endpointHost} · 端口 ${state.port}",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.faint,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        Probe.label(best),
                        style = MaterialTheme.typography.titleMedium,
                        color = p.accent,
                    )
                    Chip(
                        if (state.phase == Phase.UP) "使用中" else "已选中",
                        on = state.phase == Phase.UP,
                    )
                }
            }
        }

        // ---- toolbar: search + measure -------------------------------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(p.card)
                    .border(1.dp, p.line, RoundedCornerShape(3.dp))
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text("搜索节点 / IP", style = MaterialTheme.typography.bodySmall, color = p.faint)
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = p.ink, fontSize = 13.sp),
                    cursorBrush = SolidColor(p.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(p.accent)
                    .clickable(enabled = !state.probing, onClick = onProbe)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (state.probing) "测速中…" else "延迟测试",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.onAccent,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(p.card)
                .border(1.dp, p.line, CardShape),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text("节点", style = MaterialTheme.typography.labelSmall, color = p.faint, modifier = Modifier.weight(1f))
                Text("延迟", style = MaterialTheme.typography.labelSmall, color = p.faint)
                Spacer(Modifier.width(54.dp))
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
            if (ordered.isEmpty()) {
                Text(
                    "没有匹配的节点",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.faint,
                    modifier = Modifier.padding(14.dp),
                )
            }
            ordered.forEach { node ->
                val selected = node.host == state.endpointHost
                val favorited = state.favorites.contains(node.host)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPick(node.host) }
                        .background(if (selected) p.accentSoft else Color.Transparent)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (selected) p.accent else Color.Transparent)
                            .border(1.dp, if (selected) p.accent else p.line, RoundedCornerShape(4.dp)),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            node.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = p.ink,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            node.host,
                            style = MaterialTheme.typography.bodySmall,
                            color = p.faint,
                            fontSize = 11.sp,
                        )
                    }
                    Text(
                        Probe.label(state.latency[node.host]),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.latency[node.host] != null) p.dim else p.faint,
                    )
                    Spacer(Modifier.width(12.dp))
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .clickable { onFavorite(node.host) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (favorited) "★" else "☆",
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (favorited) p.warn else p.faint,
                        )
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(p.line.copy(alpha = 0.5f)))
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Text(
                    "共 ${Endpoints.all.size} 个节点 · 已测 $measured · 收藏 ${state.favorites.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.faint,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    if (state.probing) "正在测试" else "点击行即切换",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.faint,
                )
            }
        }
    }
}

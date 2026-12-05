package com.looomix.windgap.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.looomix.windgap.UiState

/** Trace of what the tunnel did: filterable, and copyable for bug reports. */
@Composable
fun LogsScreen(
    state: UiState,
    onClear: () -> Unit,
    onKernelLog: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    var filter by remember { mutableIntStateOf(0) }
    val lines = when (filter) {
        1 -> state.logs.filterNot { it.warn }
        2 -> state.logs.filter { it.warn }
        else -> state.logs
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip("全部 ${state.logs.size}", filter == 0) { filter = 0 }
            Chip("信息", filter == 1) { filter = 1 }
            Chip("异常", filter == 2) { filter = 2 }
            Chip("拉取内核日志", false) { onKernelLog() }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip("复制日志", false, accent = true) {
                val text = state.logs.joinToString("\n") { "${it.at}  ${it.text}" }
                val clip = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clip.setPrimaryClip(ClipData.newPlainText("WINDGAP log", text))
            }
            Chip("清空", false, accent = true, onClick = onClear)
        }
        Spacer(Modifier.height(12.dp))

        if (lines.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无日志", style = MaterialTheme.typography.bodyMedium, color = p.faint)
            }
        } else {
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(lines.reversed()) { line ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            line.at,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = p.faint,
                            modifier = Modifier.width(58.dp),
                        )
                        Text(
                            line.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (line.warn) p.warn else p.dim,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, accent: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(if (on) p.accentSoft else p.card)
            .border(1.dp, if (on) p.accentSoft else p.line, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = if (on || accent) p.accent else p.chipText,
        )
    }
}

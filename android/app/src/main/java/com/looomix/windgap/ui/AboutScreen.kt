package com.looomix.windgap.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.looomix.windgap.BuildConfig
import com.looomix.windgap.UiState
import com.looomix.windgap.core.KERNEL_VERSION
import com.looomix.windgap.core.compareVersions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val REPO = "https://github.com/looomix/windgap"

/** Every link the desktop About page carries, minus the ones that do not exist on Android. */
private val LINKS = listOf(
    "项目主页" to REPO,
    "发布页" to "$REPO/releases",
    "问题反馈" to "$REPO/issues",
    "第三方声明" to "$REPO/blob/main/THIRD_PARTY_NOTICES.md",
    "许可全文（GPL-3.0）" to "$REPO/blob/main/third_party/GPL-3.0.txt",
    "内核来源" to "https://github.com/MetaCubeX/mihomo/releases",
)

/**
 * The About page: what this build is, what it embeds, where it comes from, and
 * what the user is agreeing to by running it. The desktop client keeps the same
 * five cards; Android drops the remote-control card because there is no
 * controller service in this app to hand a code to.
 */
@Composable
fun AboutScreen(
    state: UiState,
    onDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var checking by remember { mutableStateOf(false) }
    var updateNote by remember { mutableStateOf("尚未检查") }
    var latestTag by remember { mutableStateOf("—") }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        // ---- masthead ------------------------------------------------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            BrandMark(size = 56)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    "WINDGAP",
                    style = MaterialTheme.typography.titleLarge,
                    color = p.ink,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.6.sp,
                )
                Text("风隙 · WARP 客户端", style = MaterialTheme.typography.bodySmall, color = p.faint)
            }
        }
        Spacer(Modifier.height(14.dp))

        SectionCard("本程序") {
            KeyValue("名称", "WINDGAP 风隙")
            Spacer(Modifier.height(10.dp))
            KeyValue("版本", "v${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
            Spacer(Modifier.height(10.dp))
            KeyValue("构建", "Android · Jetpack Compose")
            Spacer(Modifier.height(10.dp))
            KeyValue("内核", "mihomo $KERNEL_VERSION")
            Spacer(Modifier.height(10.dp))
            KeyValue("内核许可", "GPL-3.0")
            Spacer(Modifier.height(10.dp))
            KeyValue("协议引擎", "WireGuard · AWG · MASQUE")
            Spacer(Modifier.height(10.dp))
            KeyValue("设备", "${Build.SUPPORTED_ABIS.firstOrNull() ?: "—"} · API ${Build.VERSION.SDK_INT}")
            Spacer(Modifier.height(10.dp))
            KeyValue("当前后端", state.engineName.ifBlank { "尚未连接" })
        }

        SectionCard("客户端更新") {
            KeyValue("当前版本", "v${BuildConfig.VERSION_NAME}")
            Spacer(Modifier.height(10.dp))
            KeyValue("最新版本", latestTag)
            Spacer(Modifier.height(10.dp))
            KeyValue("状态", updateNote)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(if (checking) "检查中…" else "检查更新", warn = false) {
                    if (checking) return@OutlineButton
                    checking = true
                    updateNote = "正在查询 GitHub…"
                    scope.launch {
                        val rel = runCatching { fetchLatestRelease() }.getOrNull()
                        checking = false
                        if (rel == null) {
                            latestTag = "—"
                            updateNote = "检查失败，请稍后重试（可能需要网络代理）"
                        } else {
                            latestTag = rel.first
                            updateNote = when {
                                compareVersions(rel.first, BuildConfig.VERSION_NAME) > 0 ->
                                    "有新版本 ${rel.first}，可在发布页下载"
                                compareVersions(rel.first, BuildConfig.VERSION_NAME) == 0 ->
                                    "已是最新版本"
                                else -> "已是最新（本地版本高于发布页）"
                            }
                        }
                    }
                }
                OutlineButton("打开发布页", warn = false) { openUrl(ctx, "$REPO/releases") }
            }
        }

        SectionCard("项目链接") {
            LINKS.forEachIndexed { i, (label, url) ->
                if (i > 0) Spacer(Modifier.height(8.dp))
                LinkRow(label, url) { openUrl(ctx, url) }
            }
        }

        SectionCard("开源与许可") {
            Text(
                "界面与内核分离：内核是 MetaCubeX/mihomo（GPL-3.0），以 gomobile 静态编译进 APK，" +
                    "在独立进程 :core 中运行；界面代码与桌面版共用一套设计语言。" +
                    "本程序只在你自己的设备上配置一条加密隧道，不提供、不代理、不转售任何服务器资源。",
                style = MaterialTheme.typography.bodySmall,
                color = p.dim,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("复制诊断", warn = false, onClick = onDiagnostics)
                OutlineButton("打开发布页", warn = false) { openUrl(ctx, "$REPO/releases") }
            }
        }

        SectionCard("免责声明") {
            Disclaimer()
        }

        Spacer(Modifier.height(6.dp))
        Text(
            "本软件开源免费，仅供学习交流使用，禁止售卖！",
            style = MaterialTheme.typography.bodySmall,
            color = p.warn,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Disclaimer() {
    val p = LocalPalette.current
    val paras = listOf(
        "本软件按「现状」提供，不附带任何明示或默示担保，包括但不限于可用性、速度、稳定性与特定用途适用性。作者与贡献者不对使用或无法使用本软件造成的任何直接、间接损失承担责任。",
        "请在合法前提下使用。不同国家和地区对加密隧道、代理与 VPN 类工具有不同规定（登记、许可、仅限企业使用或完全禁止等），部分地区的入境、居留与雇佣场景也可能涉及合规审查。是否可用、如何申报，由使用者自行确认并承担全部后果。",
        "禁止用于任何违法用途：侵入或干扰他人网络与设备、规避当地监管、传播违法信息、侵犯他人知识产权与隐私，或其他违反所在地法律的行为。",
        "本软件不提供任何服务器或网络出口：WARP 由 Cloudflare 提供，其可用性、速度与策略由 Cloudflare 决定，与本项目无关；本项目也不代收费用、不提供账号。",
        "本软件不收集、不上传浏览记录与连接内容。配置、账号与日志仅保存在本机应用私有目录，卸载即删除。",
        "名称、图标与界面为本项目所有；mihomo 及其它第三方组件遵循各自的许可证，详见「第三方声明」与「许可全文」。",
    )
    paras.forEachIndexed { i, t ->
        if (i > 0) Spacer(Modifier.height(10.dp))
        Row {
            Text("·", color = p.faint, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.width(8.dp))
            Text(t, style = MaterialTheme.typography.bodySmall, color = p.dim)
        }
    }
}

@Composable
private fun LinkRow(label: String, url: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = p.ink)
        Text(
            url.removePrefix("https://"),
            style = MaterialTheme.typography.bodySmall,
            color = p.accent,
        )
    }
}

private fun openUrl(ctx: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(intent) }
}

/** Latest release tag and page, straight from the GitHub API. */
private suspend fun fetchLatestRelease(): Pair<String, String>? = withContext(Dispatchers.IO) {
    val conn = (URL("https://api.github.com/repos/looomix/windgap/releases/latest")
        .openConnection() as HttpURLConnection).apply {
        connectTimeout = 8000
        readTimeout = 8000
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("User-Agent", "WINDGAP-Android")
    }
    try {
        if (conn.responseCode != 200) return@withContext null
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val o = JSONObject(body)
        val tag = o.optString("tag_name").ifBlank { return@withContext null }
        tag to o.optString("html_url")
    } finally {
        conn.disconnect()
    }
}

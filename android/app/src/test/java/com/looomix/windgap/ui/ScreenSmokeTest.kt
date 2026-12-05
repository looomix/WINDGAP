package com.looomix.windgap.ui

import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.looomix.windgap.LogLine
import com.looomix.windgap.Phase
import com.looomix.windgap.ThemeMode
import com.looomix.windgap.UiState
import com.looomix.windgap.core.WarpAccount
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Composes every screen inside a real (Robolectric) window at phone size. This
 * catches the failures a compiler cannot: missing resources, a bad theme read,
 * a layout that throws while measuring, a crash inside the composition.
 *
 * It is deliberately not a pixel test — this project has no device farm, and a
 * green bitmap proves less than an exception-free composition does.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenSmokeTest {

    private val account = WarpAccount(
        privateKey = "cHJpdmF0ZWtleQ==",
        publicKey = "kO3H2mS8Vq1XyZ4T7pQ0rB5cD6eF8gH9iJ2kL3mN4oP=",
        peerPublicKey = "bmFtZXNwYWNlcGVlcg==",
        addressV4 = "172.16.0.2",
        addressV6 = "2606:4700:110:8a36::1",
        accountId = "8f3c1d0a-77b2-4a55-9c2e-1b7f6a3d5e21",
        endpointHost = "162.159.192.1",
    )

    private val down = UiState(
        phase = Phase.DOWN,
        account = account,
        endpointHost = "162.159.192.1",
        logs = sampleLogs,
        theme = ThemeMode.LIGHT,
    )

    private val up = down.copy(
        phase = Phase.UP,
        startedAt = System.currentTimeMillis() - 263_000,
        exitIp = "104.16.132.229",
        exitCountry = "HK",
        rxBytes = 18_940_211,
        txBytes = 3_204_115,
        connectedPath = "162.159.192.1:2408",
        latencyMs = 54,
        rxRate = 38_500f,
        txRate = 4_100f,
        rxSeries = List(40) { 12_000f + it * 300f },
        txSeries = List(40) { 1_800f + it * 40f },
        peakRate = 38_500f,
        engineName = "mihomo 内核",
        transport = "WireGuard · 多端口",
        favorites = setOf("162.159.192.1"),
    )

    @Test
    fun homeConnectedLight() = compose("home-light", dark = false) {
        HomeScreen(state = up, onToggle = {}, onTransport = {})
    }

    @Test
    fun homeConnectedDark() = compose("home-dark", dark = true) {
        HomeScreen(state = up, onToggle = {}, onTransport = {})
    }

    @Test
    fun homeIdle() = compose("home-idle", dark = false) {
        HomeScreen(state = down, onToggle = {}, onTransport = {})
    }

    @Test
    fun modeList() = compose("mode", dark = false) {
        ModeScreen(
            state = up,
            onPick = {},
            onProbe = {},
            onEngine = {},
            onKernelMode = {},
            onFavorite = {},
        )
    }

    @Test
    fun logs() = compose("logs", dark = false) {
        LogsScreen(state = up, onClear = {})
    }

    @Test
    fun about() = compose("about", dark = false) {
        AboutScreen(state = up, onDiagnostics = {})
    }

    @Test
    fun settings() = compose("settings", dark = true) {
        SettingsScreen(
            state = up,
            onTheme = {},
            onReRegister = {},
            onClearLogs = {},
            onImport = { true },
            onProbe = {},
            onManual = { true },
            onKernelMode = {},
            onProxyPort = {},
            onAllowLan = {},
            onIpv6 = {},
            onDirectDomains = {},
            onProxyDomains = {},
            onKernelTransport = {},
            onAppSplit = {},
            onSplitApps = {},
            onAutoBoot = {},
            onAutoConnect = {},
        )
    }

    private fun compose(name: String, dark: Boolean, content: @Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val density = activity.resources.displayMetrics.density
        val width = (411 * density).toInt()
        val height = (891 * density).toInt()

        val view = ComposeView(activity).apply {
            setContent {
                WindgapTheme(dark = dark) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(LocalPalette.current.bg),
                    ) { content() }
                }
            }
        }
        activity.setContentView(view)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue("$name composed nothing", view.childCount > 0)
        assertTrue("$name has no height", view.height > 0)
    }

    private companion object {
        val sampleLogs = listOf(
            LogLine("10:31:02", "已载入本机 WARP 身份"),
            LogLine("10:31:09", "正在接入 162.159.192.1:2408"),
            LogLine("10:31:10", "隧道已建立（握手确认）"),
            LogLine("10:31:11", "出口 104.16.132.229 · HK"),
            LogLine("10:33:40", "下行采样 18.9 MB / 上行 3.2 MB"),
            LogLine("10:34:02", "出口信息暂时取不到（网络或 DNS 受限）", warn = true),
        )
    }
}

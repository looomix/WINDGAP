package com.looomix.windgap.ui

import android.os.Build
import com.looomix.windgap.BuildConfig
import com.looomix.windgap.UiState
import com.looomix.windgap.core.KERNEL_VERSION

/**
 * One copy-pasteable block describing this device, the tunnel, and the tail of
 * the log. Shared by Settings and About so a bug report always carries the same
 * fields.
 */
fun diagnostics(state: UiState): String = buildString {
    appendLine("WINDGAP Android ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    appendLine("kernel=mihomo $KERNEL_VERSION abi=${Build.SUPPORTED_ABIS.firstOrNull() ?: "-"} sdk=${Build.VERSION.SDK_INT}")
    appendLine("phase=${state.phase} engine=${state.engineName}")
    appendLine("endpoint=${state.endpointHost}:${state.port} identities=${state.identities}")
    appendLine("kernel_mode=${state.kernelMode.stored} port=${state.proxyPort} lan=${state.allowLan} v6=${state.ipv6}")
    appendLine("wire=${state.kernelTransport.stored} split=${state.appSplit.stored}/${state.splitApps.size}")
    appendLine("exit=${state.exitIp ?: "-"} loc=${state.exitCountry ?: "-"} rtt=${state.latencyMs ?: "-"}")
    appendLine("rx=${state.rxBytes} tx=${state.txBytes}")
    appendLine("account=${state.account?.accountId ?: "-"}")
    appendLine("--- log ---")
    state.logs.forEach { appendLine("${it.at} ${it.text}") }
}

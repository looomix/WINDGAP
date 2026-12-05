package com.looomix.windgap.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Everything the `:core` process needs, written by the UI process right before
 * the service starts.
 *
 * `SharedPreferences` is not shared between processes: the `:core` process
 * keeps its own cached copy, so a transport the user changed in the UI was
 * still read as the old one — the core then started with a stale config, and
 * every retry after the first failure reused it. Passing the request as a file
 * makes the process boundary explicit.
 */
data class CoreRequest(
    val account: WarpAccount,
    val options: KernelOptions,
    val host: String,
) {

    fun toJson(): JSONObject = JSONObject().apply {
        put("account", account.toJson())
        put("host", host)
        put("options", JSONObject().apply {
            put("proxy_port", options.proxyPort)
            put("allow_lan", options.allowLan)
            put("ipv6", options.ipv6)
            put("mode", options.mode.stored)
            put("direct_domains", JSONArray(options.directDomains))
            put("proxy_domains", JSONArray(options.proxyDomains))
            put("ports", JSONArray(options.ports))
            put("transport", options.transport.stored)
            put("custom_dns", JSONArray(options.customDns))
            put("publish_dns", options.publishDns)
            put("dns_leak", options.dnsLeak)
            put("app_split", options.appSplit.stored)
            put("split_apps", JSONArray(options.splitApps.toList()))
            put("masque", options.masque?.toJson())
            put("masque_inner", options.masqueInner?.toJson())
            put("inner", options.inner?.toJson())
        })
    }

    companion object {
        private const val FILE = "core-request.json"

        fun write(dir: File, request: CoreRequest) {
            File(dir, FILE).writeText(request.toJson().toString())
        }

        fun read(dir: File): CoreRequest? = runCatching {
            val file = File(dir, FILE)
            if (!file.exists()) return null
            val root = JSONObject(file.readText())
            val account = WarpAccount.fromJson(root.getJSONObject("account")) ?: return null
            val o = root.getJSONObject("options")
            val options = KernelOptions(
                proxyPort = o.optInt("proxy_port", KernelConfig.SOCKS_PORT),
                allowLan = o.optBoolean("allow_lan", false),
                ipv6 = o.optBoolean("ipv6", false),
                mode = KernelMode.of(o.optString("mode")),
                directDomains = o.optJSONArray("direct_domains").strings(),
                proxyDomains = o.optJSONArray("proxy_domains").strings(),
                ports = o.optJSONArray("ports")?.ints()?.takeIf { it.isNotEmpty() } ?: Endpoints.ports,
                transport = KernelTransport.of(o.optString("transport")),
                customDns = o.optJSONArray("custom_dns").strings(),
                publishDns = o.optBoolean("publish_dns", true),
                dnsLeak = o.optBoolean("dns_leak", true),
                masque = o.optJSONObject("masque")?.let { MasqueAccount.fromJson(it) },
                inner = o.optJSONObject("inner")?.let { WarpAccount.fromJson(it) },
                masqueInner = o.optJSONObject("masque_inner")?.let { MasqueAccount.fromJson(it) },
                appSplit = AppSplit.of(o.optString("app_split")),
                splitApps = o.optJSONArray("split_apps").strings().toSet(),
            )
            CoreRequest(account, options, root.optString("host").ifBlank { account.endpointHost })
        }.getOrNull()

        private fun JSONArray?.strings(): List<String> {
            if (this == null) return emptyList()
            return (0 until length()).mapNotNull { optString(it, "").ifBlank { null } }
        }
    }
}

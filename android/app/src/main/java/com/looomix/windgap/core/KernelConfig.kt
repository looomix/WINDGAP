package com.looomix.windgap.core

/**
 * What the mihomo core does with the traffic it captures. The desktop build
 * exposes the same two presets in its routing page; keeping the names identical
 * means the two clients describe themselves the same way.
 */
enum class KernelMode(val stored: String, val label: String) {
    GLOBAL("global", "全局"),
    CN_DIRECT("cn-direct", "绕过大陆");

    companion object {
        fun of(stored: String?): KernelMode =
            entries.firstOrNull { it.stored == stored } ?: GLOBAL
    }
}

/**
 * Generates the mihomo config the Android build hands to the in-process core.
 *
 * The desktop build writes a similar file and launches mihomo as a sidecar;
 * Android cannot exec a binary from app storage, so the same core is compiled in
 * through gomobile and driven from a VpnService-owned TUN descriptor. The TUN
 * section is the only part that differs: `file-descriptor` replaces
 * `auto-route`, because the descriptor is created by [android.net.VpnService]
 * and handed over rather than opened by mihomo itself.
 */
object KernelConfig {

    /** Ports the core listens on inside the VPN. Local-only, never exposed. */
    const val SOCKS_PORT = 7890
    const val CONTROLLER_PORT = 9090

    fun build(
        account: WarpAccount,
        host: String,
        port: Int,
        fd: Int,
        mode: KernelMode = KernelMode.GLOBAL,
        mtu: Int = 1500,
    ): String {
        require(fd > 0) { "TUN descriptor must be open before the core starts" }
        require(port in 1..65535) { "port out of range: $port" }

        val v4 = account.addressV4.substringBefore('/').ifBlank { "172.16.0.2" }
        val v6 = account.addressV6.substringBefore('/').ifBlank { null }

        return buildString {
            appendLine("mixed-port: $SOCKS_PORT")
            appendLine("allow-lan: false")
            appendLine("bind-address: 127.0.0.1")
            appendLine("mode: rule")
            appendLine("log-level: warning")
            appendLine("ipv6: false")
            appendLine("external-controller: 127.0.0.1:$CONTROLLER_PORT")
            appendLine("profile:")
            appendLine("  store-selected: true")
            appendLine("  store-fake-ip: true")
            appendLine()
            appendLine("tun:")
            appendLine("  enable: true")
            appendLine("  stack: gvisor")
            appendLine("  device: windgap0")
            appendLine("  file-descriptor: $fd")
            appendLine("  auto-route: false")
            appendLine("  auto-detect-interface: false")
            appendLine("  mtu: $mtu")
            appendLine("  dns-hijack:")
            appendLine("    - any:53")
            appendLine()
            appendLine("dns:")
            appendLine("  enable: true")
            appendLine("  listen: 127.0.0.1:1053")
            appendLine("  ipv6: false")
            appendLine("  enhanced-mode: fake-ip")
            appendLine("  fake-ip-range: 198.18.0.1/16")
            appendLine("  default-nameserver:")
            appendLine("    - 1.1.1.1")
            appendLine("    - 1.0.0.1")
            appendLine("  nameserver:")
            appendLine("    - 1.1.1.1")
            appendLine("    - 1.0.0.1")
            appendLine()
            appendLine("proxies:")
            appendLine("  - name: warp")
            appendLine("    type: wireguard")
            append("    server: ").appendLine(host)
            appendLine("    port: $port")
            appendLine("    ip: $v4")
            if (v6 != null) appendLine("    ipv6: $v6")
            appendLine("    private-key: ${account.privateKey}")
            appendLine("    public-key: ${account.peerPublicKey}")
            appendLine("    udp: true")
            appendLine("    mtu: 1280")
            appendLine()
            appendLine("proxy-groups:")
            appendLine("  - name: PROXY")
            appendLine("    type: select")
            appendLine("    proxies:")
            appendLine("      - warp")
            appendLine("      - DIRECT")
            appendLine()
            appendLine("rules:")
            rules(mode).forEach { appendLine("  - $it") }
        }
    }

    /**
     * Private ranges and the local controller stay direct in both presets: a
     * LAN NAS or a Chromecast that suddenly goes through Cloudflare is the
     * fastest way to make a user uninstall a VPN.
     */
    fun rules(mode: KernelMode): List<String> = buildList {
        add("IP-CIDR,127.0.0.0/8,DIRECT,no-resolve")
        add("IP-CIDR,10.0.0.0/8,DIRECT,no-resolve")
        add("IP-CIDR,172.16.0.0/12,DIRECT,no-resolve")
        add("IP-CIDR,192.168.0.0/16,DIRECT,no-resolve")
        add("IP-CIDR,100.64.0.0/10,DIRECT,no-resolve")
        if (mode == KernelMode.CN_DIRECT) {
            add("GEOIP,CN,DIRECT")
        }
        add("MATCH,PROXY")
    }

    /** The config with the device key masked, safe for the log ring. */
    fun redact(config: String): String =
        config.replace(KEY_LINE, "    private-key: <redacted>")

    private val KEY_LINE = Regex("(?m)^\\s*private-key:\\s*.*$")
}

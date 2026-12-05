package com.looomix.windgap.core

/**
 * What the mihomo core does with the traffic it captures. The desktop build
 * exposes the same three presets in its routing page; keeping the names identical
 * means the two clients describe themselves the same way.
 */
enum class KernelMode(val stored: String, val label: String) {
    GLOBAL("global", "全局"),
    CN_DIRECT("cn-direct", "绕过大陆"),
    CUSTOM("custom", "自定义");

    companion object {
        fun of(stored: String?): KernelMode =
            entries.firstOrNull { it.stored == stored } ?: GLOBAL
    }
}

/**
 * Which wire format the core speaks to the WARP edge.
 *
 * [AWG] is AmneziaWG: the same WireGuard handshake with junk packets and
 * padded init frames in front of it, which the edge silently drops and a DPI
 * box sees as noise. mihomo carries the implementation itself
 * (`amnezia-wg-option` on the wireguard outbound), so this is a config switch,
 * not a second engine.
 */
enum class KernelTransport(val stored: String, val label: String) {
    WIREGUARD("wg", "WireGuard"),
    AWG("awg", "AWG"),

    /**
     * WARP-in-WARP: two enrolled devices chained with `dialer-proxy`, so the
     * inner handshake leaves the phone already wrapped in the outer tunnel.
     * Cloudflare sees two unrelated peers and one of them only ever talks to the
     * other's exit.
     */
    GOOL("gool", "GOOL"),

    /**
     * MASQUE over HTTP/3. A different credential, not a different network: the
     * client proves itself with an ECDSA certificate instead of a curve25519
     * key, so a MASQUE run needs its own enrolment ([MasqueRegistrar]).
     */
    MASQUE("masque", "MASQUE"),

    /**
     * The same CONNECT-IP tunnel carried over HTTP/2 instead of QUIC. Cloudflare
     * exposes it on separate anycast addresses, so the config sweeps the whole
     * candidate set in one url-test group: whichever edge still answers h2 wins,
     * and if none does the failure is a real one, reported with the TLS reason.
     */
    MASQUE_H2("masque-h2", "MASQUE H2"),

    /**
     * The second layer runs *inside* the first: the inner CONNECT-IP handshake
     * is carried by the outer tunnel's L3 forwarding, so Cloudflare sees a
     * client that already sits behind WARP. mihomo cannot chain its own masque
     * outbound that way, so this transport bypasses the core and talks
     * straight to the bridge ([wgbridge.startMasqueNestLayers]).
     */
    MASQUE_MM("masque-mm", "MASQUE in MASQ");

    companion object {
        fun of(stored: String?): KernelTransport =
            entries.firstOrNull { it.stored == stored } ?: WIREGUARD
    }
}

/**
 * Per-app routing. Both presets are enforced by [android.net.VpnService]
 * itself, before a single packet reaches the core, so they work the same for
 * every transport.
 */
enum class AppSplit(val stored: String, val label: String) {
    OFF("off", "全部应用"),
    ONLY("only", "仅选中的应用"),
    EXCEPT("except", "除选中的应用");

    companion object {
        fun of(stored: String?): AppSplit =
            entries.firstOrNull { it.stored == stored } ?: OFF
    }
}

/** Everything the settings page can change about the core's behaviour. */
data class KernelOptions(
    /** Local mixed HTTP/SOCKS port, LAN-reachable only when [allowLan] is on. */
    val proxyPort: Int = 7890,
    val allowLan: Boolean = false,
    /** Dual-stack TUN. Off by default: many CN carriers drop v6 for WARP. */
    val ipv6: Boolean = false,
    val mode: KernelMode = KernelMode.GLOBAL,
    val directDomains: List<String> = emptyList(),
    val proxyDomains: List<String> = emptyList(),
    /** Ports the core may try, one outbound each. */
    val ports: List<Int> = Endpoints.ports,
    val mtu: Int = 1500,
    /** Resolvers the core forwards to; empty means Cloudflare's pair. */
    val customDns: List<String> = emptyList(),
    /** Hand resolvers to the phone through the VPN interface at all. */
    val publishDns: Boolean = true,
    /** Intercept every :53 packet, including apps that hardcode a resolver. */
    val dnsLeak: Boolean = true,
    val transport: KernelTransport = KernelTransport.WIREGUARD,
    /** Present once a MASQUE device is enrolled; required by [KernelTransport.MASQUE]. */
    val masque: MasqueAccount? = null,
    /** Second identity for [KernelTransport.GOOL]; the first one rides outside. */
    val inner: WarpAccount? = null,
    /** Second MASQUE enrolment, only used by [KernelTransport.MASQUE_MM]. */
    val masqueInner: MasqueAccount? = null,
    val appSplit: AppSplit = AppSplit.OFF,
    /** Packages named by [appSplit]; ignored when it is [AppSplit.OFF]. */
    val splitApps: Set<String> = emptySet(),
)

/**
 * Generates the mihomo config the Android build hands to the in-process core.
 *
 * The desktop build writes a similar file and launches mihomo as a sidecar;
 * Android cannot exec a binary from app storage, so the same core is compiled in
 * through gomobile and driven from a VpnService-owned TUN descriptor. The TUN
 * section is the only part that differs: `file-descriptor` replaces `auto-route`,
 * because the descriptor is created by [android.net.VpnService] and handed over
 * rather than opened by mihomo itself.
 *
 * Port fallback happens *inside* the core. One outbound per WARP port plus a
 * url-test group means mihomo performs the handshake that decides which port
 * works, at the moment traffic starts — instead of the client tearing the whole
 * interface down and rebuilding it once per port, which is what made the connect
 * key jump on a network that filters UDP/2408.
 */
object KernelConfig {

    /** Cloudflare's resolvers, the ones WARP itself hands out. */
    val DEFAULT_DNS = listOf("1.1.1.1", "1.0.0.1")

    /**
     * The HTTP/2 listener is a different service from the QUIC one: it answers
     * on `zt-masque.cloudflareclient.com`, not on the consumer SNI. Verified
     * against a real WARP enrolment: 162.159.198.2:443 negotiates ALPN h2 and
     * returns `warp=on` through mihomo's `network: h2` outbound.
     */
    const val MASQUE_H2_SNI = "zt-masque.cloudflareclient.com"

    /**
     * Edges and ports that have answered h2. 8443 is served by the same
     * listener, which matters on networks that drop 443/UDP but allow the
     * alternate TLS port. Sweeping is cheap — one handshake each, decided by
     * url-test.
     */
    val MASQUE_H2_CANDIDATES = listOf(
        "162.159.198.2" to 443,
        "162.159.198.1" to 443,
        "162.159.199.1" to 443,
        "162.159.199.2" to 443,
        "162.159.198.2" to 8443,
        "162.159.199.1" to 8443,
    )

    /** Default mixed port; the settings page may move it. */
    const val SOCKS_PORT = 7890
    const val CONTROLLER_PORT = 9090

    private const val HEALTH_URL = "http://cp.cloudflare.com/generate_204"

    fun build(
        account: WarpAccount,
        host: String,
        fd: Int,
        options: KernelOptions = KernelOptions(),
    ): String {
        require(fd > 0) { "TUN descriptor must be open before the core starts" }
        require(options.proxyPort in 1..65535) { "port out of range: ${options.proxyPort}" }

        val ports = options.ports.filter { it in 1..65535 }.distinct().ifEmpty { listOf(2408) }
        val resolvers = options.customDns.filter { it.isNotBlank() }.ifEmpty { DEFAULT_DNS }
        val v4 = account.addressV4.substringBefore('/').ifBlank { "172.16.0.2" }
        val v6 = account.addressV6.substringBefore('/').ifBlank { null }

        return buildString {
            appendLine("mixed-port: ${options.proxyPort}")
            appendLine("allow-lan: ${options.allowLan}")
            appendLine("bind-address: ${if (options.allowLan) "*" else "127.0.0.1"}")
            appendLine("mode: rule")
            appendLine("log-level: warning")
            appendLine("ipv6: ${options.ipv6}")
            appendLine("external-controller: 127.0.0.1:$CONTROLLER_PORT")
            appendLine("profile:")
            appendLine("  store-selected: false")
            appendLine()
            appendLine("tun:")
            appendLine("  enable: true")
            appendLine("  stack: gvisor")
            appendLine("  device: windgap0")
            appendLine("  file-descriptor: $fd")
            appendLine("  auto-route: false")
            appendLine("  auto-detect-interface: false")
            appendLine("  mtu: ${options.mtu}")
            if (options.dnsLeak) {
                appendLine("  dns-hijack:")
                appendLine("    - any:53")
                // Some resolvers fall back to TCP the moment a UDP answer looks
                // slow, and a TCP query that misses the hijack leaves the app
                // with no name resolution at all.
                appendLine("    - tcp://any:53")
            }
            appendLine()
            appendLine("dns:")
            appendLine("  enable: true")
            // Only reachable from the phone unless LAN sharing was asked for;
            // an open resolver on a café Wi-Fi is a gift to the network.
            appendLine("  listen: ${if (options.allowLan) "0.0.0.0" else "127.0.0.1"}:1053")
            appendLine("  ipv6: ${options.ipv6}")
            appendLine("  enhanced-mode: fake-ip")
            appendLine("  fake-ip-range: 198.18.0.1/16")
            appendLine("  default-nameserver:")
            appendLine("    - 1.1.1.1")
            appendLine("    - 1.0.0.1")
            // Resolve the proxy edge itself directly; everything else follows
            // the routing rules, so a proxied name is looked up through the
            // tunnel instead of over a carrier link that often blocks 1.1.1.1.
            // Mirrors the desktop session config.
            appendLine("  respect-rules: true")
            appendLine("  proxy-server-nameserver:")
            appendLine("    - 1.1.1.1")
            appendLine("    - 1.0.0.1")
            appendLine("  nameserver:")
            resolvers(options).forEach { appendLine("    - $it") }
            appendLine()
            appendLine("proxies:")
            // What the group balances over: one entry per usable outbound.
            val members = when (options.transport) {
                KernelTransport.MASQUE, KernelTransport.MASQUE_H2 -> {
                    val masque = requireNotNull(options.masque) {
                        "MASQUE 需要先注册 MASQUE 设备"
                    }
                    if (options.transport == KernelTransport.MASQUE_H2) {
                        // One outbound per candidate edge, all sharing the same
                        // credential: h2 is served by a different anycast set
                        // than h3, and which address answers varies by network.
                        MASQUE_H2_CANDIDATES.mapIndexed { index, (address, port) ->
                            writeMasque(
                                masque,
                                options,
                                address = address,
                                port = port,
                                h2 = true,
                                name = "warp-h2-$index",
                            )
                        }
                    } else {
                        listOf(writeMasque(masque, options))
                    }
                }
                KernelTransport.MASQUE_MM -> error("MASQUE in MASQUE 由桥直接承载，不生成内核配置")
                KernelTransport.GOOL -> writeNested(host, ports, v4, v6, account, options)
                else -> {
                    // One junk profile for every outbound of this run: the edge
                    // drops unknown packets, so the only thing the numbers
                    // change is what a middlebox sees. Desktop regenerates them
                    // each connect; so do we.
                    val awg = if (options.transport == KernelTransport.AWG) AwgJunk.random() else null
                    ports.forEach { port ->
                        writeWireGuard(
                            name = "warp-$port",
                            host = host,
                            port = port,
                            v4 = v4,
                            v6 = if (options.ipv6) v6 else null,
                            privateKey = account.privateKey,
                            peerKey = account.peerPublicKey,
                            junk = awg,
                        )
                    }
                    ports.map { "warp-$it" }
                }
            }
            appendLine()
            appendLine("proxy-groups:")
            appendLine("  - name: PROXY")
            appendLine("    type: url-test")
            appendLine("    url: $HEALTH_URL")
            appendLine("    interval: 120")
            appendLine("    timeout: 5000")
            appendLine("    tolerance: 60")
            appendLine("    lazy: false")
            appendLine("    proxies:")
            members.forEach { appendLine("      - $it") }
            appendLine()
            appendLine("rules:")
            rules(options).forEach { appendLine("  - $it") }
        }
    }

    /** One WireGuard outbound; [proxy] chains it behind another outbound. */
    private fun StringBuilder.writeWireGuard(
        name: String,
        host: String,
        port: Int,
        v4: String,
        v6: String?,
        privateKey: String,
        peerKey: String,
        junk: AwgJunk? = null,
        proxy: String? = null,
    ) {
        appendLine("  - name: $name")
        appendLine("    type: wireguard")
        if (proxy != null) appendLine("    dialer-proxy: $proxy")
        append("    server: ").appendLine(host)
        appendLine("    port: $port")
        appendLine("    ip: $v4")
        if (v6 != null) appendLine("    ipv6: $v6")
        appendLine("    private-key: $privateKey")
        appendLine("    public-key: $peerKey")
        appendLine("    udp: true")
        appendLine("    mtu: 1280")
        // Endpoint may be typed as a host name; resolve it through the core's
        // own resolver instead of the system one.
        appendLine("    remote-dns-resolve: true")
        appendLine("    dns:")
        appendLine("      - 1.1.1.1")
        junk?.writeTo(this)
    }

    /**
     * GOOL: every inner outbound dials through the outer one with the same port,
     * so a dead port is retried end-to-end by the url-test group rather than
     * leaving a half-open chain behind.
     */
    private fun StringBuilder.writeNested(
        host: String,
        ports: List<Int>,
        v4: String,
        v6: String?,
        outer: WarpAccount,
        options: KernelOptions,
    ): List<String> {
        val inner = requireNotNull(options.inner) { "GOOL 需要第二个设备身份" }
        val innerV4 = inner.addressV4.substringBefore('/').ifBlank { "172.16.0.2" }
        val innerV6 = inner.addressV6.substringBefore('/').ifBlank { null }
        ports.forEach { port ->
            writeWireGuard(
                name = "warp-$port",
                host = host,
                port = port,
                v4 = v4,
                v6 = v6,
                privateKey = outer.privateKey,
                peerKey = outer.peerPublicKey,
            )
            writeWireGuard(
                name = "warp-$port-in",
                host = host,
                port = port,
                v4 = innerV4,
                v6 = if (options.ipv6) innerV6 else null,
                privateKey = inner.privateKey,
                peerKey = inner.peerPublicKey,
                proxy = "warp-$port",
            )
        }
        return ports.map { "warp-$it-in" }
    }

    /**
     * The MASQUE outbound. The endpoint is an address on the edge's MASQUE pool
     * (not the WireGuard one), TLS is authenticated with the enrolled ECDSA
     * certificate, and the interface addresses come from that enrolment — a
     * WireGuard identity has none of these. `network: h2` switches the tunnel
     * to the HTTP/2 listener, which lives behind a different SNI.
     */
    private fun StringBuilder.writeMasque(
        masque: MasqueAccount,
        options: KernelOptions,
        address: String = masque.endpoint,
        port: Int = 443,
        h2: Boolean = false,
        name: String = "warp-masque",
    ): String {
        val v6 = masque.addressV6.substringBefore('/').ifBlank { null }
        appendLine("  - name: $name")
        appendLine("    type: masque")
        appendLine("    server: $address")
        if (h2) appendLine("    network: h2")
        appendLine("    port: $port")
        appendLine("    private-key: ${masque.privateKeyDer}")
        appendLine("    public-key: ${masque.peerPublicKeyDer}")
        appendLine("    ip: ${masque.addressV4.substringBefore('/').ifBlank { "172.16.0.2" }}")
        if (options.ipv6 && v6 != null) appendLine("    ipv6: $v6")
        appendLine("    sni: ${if (h2) MASQUE_H2_SNI else MasqueAccount.SNI}")
        appendLine("    udp: true")
        appendLine("    mtu: 1280")
        // The default stack for a masque outbound is mipstack, and it took the
        // :core process down on a real phone a second after start. gVisor is
        // already compiled in for the TUN device and is the stack that has been
        // running in production here, so pin it instead of trusting the default.
        // Note the mapping form: a scalar would not decode into IPStackOption.
        appendLine("    ip-stack:")
        appendLine("      mode: gvisor")
        // BBR keeps the tunnel usable on lossy mobile links; the default cubic
        // collapses as soon as one packet goes missing, which on LTE is often.
        appendLine("    congestion-controller: bbr")
        appendLine("    remote-dns-resolve: true")
        appendLine("    dns:")
        appendLine("      - 1.1.1.1")
        return name
    }

    /**
     * Private ranges and the loopback controller stay direct in every preset: a
     * LAN NAS or a Chromecast that suddenly goes through Cloudflare is the
     * fastest way to make a user uninstall a VPN.
     *
     * No GEOIP rule is used. mihomo would fetch the 12 MB geo database at first
     * start, and on a phone behind the very network this app is meant to fix that
     * download is the first thing to fail — a routing preset that silently needs
     * the internet to boot is worse than one that matches on domain suffix.
     */
    fun rules(options: KernelOptions): List<String> = buildList {
        add("IP-CIDR,127.0.0.0/8,DIRECT,no-resolve")
        add("IP-CIDR,10.0.0.0/8,DIRECT,no-resolve")
        add("IP-CIDR,172.16.0.0/12,DIRECT,no-resolve")
        add("IP-CIDR,192.168.0.0/16,DIRECT,no-resolve")
        add("IP-CIDR,100.64.0.0/10,DIRECT,no-resolve")
        add("IP-CIDR,224.0.0.0/4,DIRECT,no-resolve")

        options.directDomains.forEach { add("DOMAIN-SUFFIX,$it,DIRECT") }
        options.proxyDomains.forEach { add("DOMAIN-SUFFIX,$it,PROXY") }

        when (options.mode) {
            // Domestic names by suffix; everything else rides the tunnel. The
            // core has no geo database on this build, so this is the honest
            // offline approximation and the settings page says so.
            KernelMode.CN_DIRECT -> add("DOMAIN-SUFFIX,cn,DIRECT")
            KernelMode.CUSTOM, KernelMode.GLOBAL -> Unit
        }
        add("MATCH,PROXY")
    }

    /**
     * AmneziaWG's handshake camouflage: `jc` junk packets of `jmin..jmax` bytes
     * are sent before the real init frame. Ranges are the ones the desktop
     * client uses, so both builds look the same on the wire.
     */
    data class AwgJunk(val jc: Int, val jmin: Int, val jmax: Int) {

        /**
         * Emits the option block. `version: 3` picks mihomo's amneziawg-go
         * device; `s1..s4 = 0` and `h1..h4 = 1..4` keep the handshake and
         * data frames byte-identical to plain WireGuard, so the only change on
         * the wire is the junk in front of them. That combination is the one
         * verified against the real WARP edge: with the library's default
         * header types the edge never answers, because Cloudflare is not an
         * AmneziaWG server and only tolerates the noise, not a rewritten
         * handshake type.
         */
        fun writeTo(sb: StringBuilder) {
            sb.appendLine("    amnezia-wg-option:")
            sb.appendLine("      version: 3")
            sb.appendLine("      jc: $jc")
            sb.appendLine("      jmin: $jmin")
            sb.appendLine("      jmax: $jmax")
            sb.appendLine("      s1: 0")
            sb.appendLine("      s2: 0")
            sb.appendLine("      s3: 0")
            sb.appendLine("      s4: 0")
            sb.appendLine("      h1: \"1\"")
            sb.appendLine("      h2: \"2\"")
            sb.appendLine("      h3: \"3\"")
            sb.appendLine("      h4: \"4\"")
        }

        companion object {
            const val JC_MIN = 4
            const val JC_MAX = 6
            const val JMIN_MIN = 10
            const val JMIN_MAX = 50
            const val SPAN_MIN = 20
            const val SPAN_MAX = 100

            fun random(random: kotlin.random.Random = kotlin.random.Random.Default): AwgJunk {
                val jc = JC_MIN + random.nextInt(JC_MAX - JC_MIN + 1)
                val jmin = JMIN_MIN + random.nextInt(JMIN_MAX - JMIN_MIN + 1)
                val jmax = jmin + SPAN_MIN + random.nextInt(SPAN_MAX - SPAN_MIN + 1)
                return AwgJunk(jc, jmin, jmax)
            }
        }
    }

    /**
     * Resolvers actually written into the config. Cloudflare's pair is the
     * default because it is anycast and reachable from inside the tunnel even
     * when the local carrier resolver is poisoned; a custom list replaces it.
     */
    fun resolvers(options: KernelOptions): List<String> =
        options.customDns.ifEmpty { listOf("1.1.1.1", "1.0.0.1") }

    /** Splits a user-typed list ("a.com, b.com  c.com") into clean suffixes. */
    fun parseDomains(raw: String): List<String> = raw
        .split(',', '\n', ' ')
        .map { it.trim().trimStart('.').lowercase() }
        .filter { it.isNotEmpty() && it.length <= 253 && !it.contains('/') }
        .distinct()

    /**
     * Same shape as [parseDomains] but for addresses: IPv4 or IPv6 literals only.
     * A typo here would otherwise reach the core as a name it tries to resolve
     * with the resolver list that contains it.
     */
    fun parseResolvers(raw: String): List<String> = raw
        .split(',', '\n', ' ')
        .map { it.trim() }
        .filter { it.isNotEmpty() && it.count { c -> c == ':' } <= 1 && it.count { c -> c == '.' } <= 3 }
        .filter { candidate ->
            candidate.isNotEmpty() && candidate.all { it.isDigit() || it == '.' || it == ':' || it in 'a'..'f' || it in 'A'..'F' }
        }
        .distinct()
        .take(4)
}

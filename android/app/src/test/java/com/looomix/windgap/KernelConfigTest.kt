package com.looomix.windgap

import com.looomix.windgap.core.KernelConfig
import com.looomix.windgap.core.KernelMode
import com.looomix.windgap.core.KernelOptions
import com.looomix.windgap.core.KernelTransport
import com.looomix.windgap.core.MasqueAccount
import com.looomix.windgap.core.WarpAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The kernel config is the one artefact the Android build hands to a program
 * that will happily route every packet on the phone, so its shape is pinned
 * here rather than eyeballed on a device.
 */
class KernelConfigTest {

    private val key = "A".repeat(43) + "="
    private val peerKey = "B".repeat(43) + "="

    private val account = WarpAccount(
        privateKey = key,
        publicKey = key,
        peerPublicKey = peerKey,
        addressV4 = "172.16.0.2/32",
        addressV6 = "2606:4700:110:8a1::2/128",
        accountId = "abc12345",
        endpointHost = "162.159.192.1",
    )

    private val masque = MasqueAccount(
        privateKeyDer = "MIGTAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBHkwdwIBAQQgAAAA",
        peerPublicKeyDer = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEAAAA",
        addressV4 = "172.16.0.2",
        addressV6 = "2606:4700:110:8a1::2",
        accountId = "masque01",
        token = "t",
    )

    private val inner = WarpAccount(
        privateKey = "C".repeat(43) + "=",
        publicKey = "C".repeat(43) + "=",
        peerPublicKey = peerKey,
        addressV4 = "172.16.0.3/32",
        addressV6 = "2606:4700:110:8a1::3/128",
        accountId = "def67890",
        endpointHost = "162.159.192.1",
    )

    private fun build(
        mode: KernelMode = KernelMode.GLOBAL,
        fd: Int = 21,
        options: KernelOptions = KernelOptions(mode = mode),
    ) = KernelConfig.build(account, "162.159.192.1", fd, options)

    @Test
    fun awgAddsJunkOptionsToEveryOutbound() {
        val cfg = build(options = KernelOptions(transport = KernelTransport.AWG))
        assertEquals(
            "each WARP port is its own outbound, so each needs the junk profile",
            4,
            Regex("amnezia-wg-option:").findAll(cfg).count(),
        )
        val jc = Regex("jc: (\\d+)").find(cfg)!!.groupValues[1].toInt()
        val jmin = Regex("jmin: (\\d+)").find(cfg)!!.groupValues[1].toInt()
        val jmax = Regex("jmax: (\\d+)").find(cfg)!!.groupValues[1].toInt()
        assertTrue("jc out of the desktop range: $jc", jc in 4..6)
        assertTrue("jmin out of the desktop range: $jmin", jmin in 10..50)
        assertTrue("jmax must stay above jmin: $jmin / $jmax", jmax > jmin)
        assertTrue("jmax spread out of range", jmax - jmin in 20..100)
    }

    @Test
    fun awgKeepsTheHandshakeByteIdenticalToWireGuard() {
        // Verified against the real edge: the v3 device with the library's
        // default header types never gets a handshake response from WARP, so
        // the config must pin the standard types and zero padding.
        val cfg = build(options = KernelOptions(transport = KernelTransport.AWG))
        listOf("version: 3", "s1: 0", "s2: 0", "s3: 0", "s4: 0").forEach {
            assertTrue("missing $it", cfg.contains(it))
        }
        // One outbound per WARP port, so each constant appears once per outbound.
        assertEquals(4, Regex("h1: \"1\"").findAll(cfg).count())
        assertEquals(4, Regex("h4: \"4\"").findAll(cfg).count())
    }

    @Test
    fun goolChainsEveryInnerOutboundThroughItsOuter() {
        val cfg = build(
            options = KernelOptions(
                transport = KernelTransport.GOOL,
                inner = inner,
            ),
        )
        // One outer and one inner per port, and the inner one must name its
        // carrier -- a chain without dialer-proxy silently falls back to direct.
        val ports = KernelOptions().ports
        ports.forEach { port ->
            assertTrue("missing outer $port", cfg.contains("name: warp-$port\n"))
            assertTrue("missing inner $port", cfg.contains("name: warp-$port-in"))
        }
        assertEquals(ports.size, Regex("dialer-proxy: warp-").findAll(cfg).count())
        assertTrue("inner identity not used", cfg.contains(inner.privateKey))
        assertTrue("inner address not used", cfg.contains("172.16.0.3"))
    }

    @Test
    fun masqueOutboundUsesTheEnrolledCertificateAndEdgePool() {
        val cfg = build(options = KernelOptions(transport = KernelTransport.MASQUE, masque = masque))
        assertTrue(cfg.contains("type: masque"))
        assertTrue(cfg.contains("server: ${MasqueAccount.DEFAULT_ENDPOINT}"))
        assertTrue(cfg.contains("private-key: ${masque.privateKeyDer}"))
        assertTrue(cfg.contains("public-key: ${masque.peerPublicKeyDer}"))
        assertTrue(cfg.contains("sni: ${MasqueAccount.SNI}"))
        // mipstack (the default) killed the :core process on a real phone;
        // gVisor is already in the build for the TUN.
        assertTrue(cfg.contains("ip-stack:\n      mode: gvisor"))
        // MASQUE terminates on 443; the WireGuard port sweep is meaningless here.
        assertFalse("WireGuard outbounds leaked into a MASQUE run", cfg.contains("type: wireguard"))
        assertFalse(cfg.contains("port: 2408"))
    }

    @Test
    fun plainWireGuardCarriesNoJunkOptions() {
        val cfg = build(options = KernelOptions(transport = KernelTransport.WIREGUARD))
        assertFalse(cfg.contains("amnezia-wg-option"))
    }

    @Test
    fun descriptorAndEndpointReachTheCore() {
        val cfg = build(fd = 77)
        assertTrue(cfg.contains("  file-descriptor: 77"))
        assertTrue(cfg.contains("    server: 162.159.192.1"))
    }

    @Test
    fun everyPortBecomesItsOwnOutbound() {
        val cfg = build()
        listOf(2408, 500, 1701, 4500).forEach { port ->
            assertTrue("port $port should have an outbound", cfg.contains("  - name: warp-$port"))
            assertTrue(cfg.contains("    port: $port"))
        }
        // The group is what the connect probe talks to; without it the delay
        // test has nothing to select between.
        assertTrue(cfg.contains("  - name: PROXY"))
        assertTrue(cfg.contains("    type: url-test"))
    }

    @Test
    fun addressesLoseTheirPrefixLength() {
        val cfg = build()
        // The core wants the bare address; "/32" there makes the peer reject the
        // config at startup instead of failing a handshake later.
        assertTrue(cfg.contains("    ip: 172.16.0.2"))
        assertFalse(cfg.contains("172.16.0.2/32"))
    }

    @Test
    fun ipv6IsOnlyWrittenWhenTheUserEnabledIt() {
        assertFalse(build().contains("    ipv6: 2606:4700:110:8a1::2"))
        val dual = build(options = KernelOptions(ipv6 = true))
        assertTrue(dual.contains("    ipv6: 2606:4700:110:8a1::2"))
        assertTrue(dual.contains("ipv6: true"))
    }

    @Test
    fun routingPresetsDifferOnlyInTheDomainRule() {
        // A GEOIP rule would make the core download a 12 MB database on first
        // start, which is the one thing this app cannot rely on.
        assertFalse(build().contains("GEOIP,CN"))
        assertFalse(build(KernelMode.CN_DIRECT).contains("GEOIP,CN"))
        assertTrue(build(KernelMode.CN_DIRECT).contains("DOMAIN-SUFFIX,cn,DIRECT"))
        assertTrue(build().trimEnd().endsWith("- MATCH,PROXY"))
    }

    @Test
    fun customDomainListsBecomeRules() {
        val cfg = build(
            options = KernelOptions(
                mode = KernelMode.CUSTOM,
                directDomains = KernelConfig.parseDomains("corp.example, nas.lan"),
                proxyDomains = KernelConfig.parseDomains(" blocked.example "),
            ),
        )
        assertTrue(cfg.contains("  - DOMAIN-SUFFIX,corp.example,DIRECT"))
        assertTrue(cfg.contains("  - DOMAIN-SUFFIX,nas.lan,DIRECT"))
        assertTrue(cfg.contains("  - DOMAIN-SUFFIX,blocked.example,PROXY"))
    }

    @Test
    fun lanSharingMovesTheListenerOffLoopback() {
        assertTrue(build().contains("bind-address: 127.0.0.1"))
        assertTrue(build().contains("allow-lan: false"))
        val shared = build(options = KernelOptions(allowLan = true, proxyPort = 10801))
        assertTrue(shared.contains("allow-lan: true"))
        assertFalse(shared.contains("bind-address: 127.0.0.1"))
        assertTrue(shared.contains("mixed-port: 10801"))
    }

    @Test
    fun privateRangesStayDirect() {
        val cfg = build()
        listOf("127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "100.64.0.0/10")
            .forEach { assertTrue("$it should bypass the tunnel", cfg.contains("IP-CIDR,$it,DIRECT")) }
    }

    @Test
    fun domainParsingTrimsAndDeduplicates() {
        assertEquals(listOf("a.com", "b.com"), KernelConfig.parseDomains(" a.com, b.com\nA.COM "))
        assertTrue(KernelConfig.parseDomains("").isEmpty())
    }

    @Test
    fun anUnopenedDescriptorIsRejected() {
        val thrown = runCatching { build(fd = 0) }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aPortOutsideTheEphemeralRangeIsRejected() {
        KernelConfig.build(account, "162.159.192.1", 21, KernelOptions(proxyPort = 70000))
    }

    @Test
    fun defaultModeIsGlobal() {
        assertEquals(KernelMode.GLOBAL, KernelMode.of(null))
        assertEquals(KernelMode.GLOBAL, KernelMode.of("nonsense"))
        assertEquals(KernelMode.CN_DIRECT, KernelMode.of("cn-direct"))
    }

    /**
     * MASQUE in MASQUE never becomes a mihomo config: the bridge carries both
     * layers itself. If this ever stops throwing, someone has quietly routed
     * the nest back through an engine that cannot express it.
     */
    @Test(expected = IllegalStateException::class)
    fun masqueInMasqueIsNotKernelConfig() {
        build(options = KernelOptions(transport = KernelTransport.MASQUE_MM, masque = masque))
    }

    /**
     * The HTTP/2 listener authenticates on its own SNI, and the sweep has to
     * cover the alternate TLS port as well: a network that drops 443/UDP is
     * exactly the case this transport exists for.
     */
    @Test
    fun masqueH2UsesTheZeroTrustSniAndSweepsBothTlsPorts() {
        val cfg = build(options = KernelOptions(transport = KernelTransport.MASQUE_H2, masque = masque))
        assertEquals(KernelConfig.MASQUE_H2_CANDIDATES.size, Regex("network: h2").findAll(cfg).count())
        assertTrue(cfg.contains("sni: ${KernelConfig.MASQUE_H2_SNI}"))
        assertFalse("h2 must not reuse the h3 SNI", cfg.contains("sni: ${MasqueAccount.SNI}"))
        assertTrue(cfg.contains("port: 8443"))
        assertTrue(cfg.contains("port: 443"))
        assertFalse(cfg.contains("network: h3"))
    }
}

package com.looomix.windgap

import com.looomix.windgap.core.KernelConfig
import com.looomix.windgap.core.KernelMode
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

    private fun build(mode: KernelMode = KernelMode.GLOBAL, port: Int = 2408, fd: Int = 21) =
        KernelConfig.build(account, "162.159.192.1", port, fd, mode)

    @Test
    fun descriptorAndEndpointReachTheCore() {
        val cfg = build(fd = 77, port = 500)
        assertTrue(cfg.contains("  file-descriptor: 77"))
        assertTrue(cfg.contains("    server: 162.159.192.1"))
        assertTrue(cfg.contains("    port: 500"))
    }

    @Test
    fun addressesLoseTheirPrefixLength() {
        val cfg = build()
        // sing-wireguard wants the bare address; "/32" there makes the peer
        // reject the config at startup instead of failing a handshake later.
        assertTrue(cfg.contains("    ip: 172.16.0.2"))
        assertTrue(cfg.contains("    ipv6: 2606:4700:110:8a1::2"))
        assertFalse(cfg.contains("172.16.0.2/32"))
    }

    @Test
    fun routingPresetsDifferOnlyInTheGeoipRule() {
        assertFalse(build(KernelMode.GLOBAL).contains("GEOIP,CN,DIRECT"))
        assertTrue(build(KernelMode.CN_DIRECT).contains("GEOIP,CN,DIRECT"))
        assertTrue(build().trimEnd().endsWith("- MATCH,PROXY"))
    }

    @Test
    fun privateRangesStayDirect() {
        val cfg = build()
        listOf("127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "100.64.0.0/10")
            .forEach { assertTrue("$it should bypass the tunnel", cfg.contains("IP-CIDR,$it,DIRECT")) }
    }

    @Test
    fun redactionHidesTheDeviceKey() {
        val cfg = build()
        assertTrue(cfg.contains("private-key: $key"))
        val redacted = KernelConfig.redact(cfg)
        assertFalse(redacted.contains(key))
        assertTrue(redacted.contains("private-key: <redacted>"))
        // Everything else survives, so a pasted log still shows the endpoint.
        assertTrue(redacted.contains("server: 162.159.192.1"))
    }

    @Test
    fun anUnopenedDescriptorIsRejected() {
        val thrown = runCatching { build(fd = 0) }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aPortOutsideTheEphemeralRangeIsRejected() {
        KernelConfig.build(account, "162.159.192.1", 70000, 21)
    }

    @Test
    fun defaultModeIsGlobal() {
        assertEquals(KernelMode.GLOBAL, KernelMode.of(null))
        assertEquals(KernelMode.GLOBAL, KernelMode.of("nonsense"))
        assertEquals(KernelMode.CN_DIRECT, KernelMode.of("cn-direct"))
    }
}

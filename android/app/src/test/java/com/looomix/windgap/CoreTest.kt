package com.looomix.windgap

import com.looomix.windgap.core.Endpoints
import com.looomix.windgap.core.WarpAccount
import com.looomix.windgap.core.WgConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {

    private val account = WarpAccount(
        privateKey = "cHJpdmF0ZQ==",
        publicKey = "cHVibGlj",
        peerPublicKey = "cGVlcg==",
        addressV4 = "172.16.0.2",
        addressV6 = "2606:4700:110:8a36::1",
        accountId = "abc",
        endpointHost = "162.159.192.1",
    )

    @Test
    fun configHasBothFamiliesAndFullTunnel() {
        val text = WgConfig.build(account, "162.159.192.1")
        assertTrue(text.contains("Address = 172.16.0.2/32, 2606:4700:110:8a36::1/128"))
        assertTrue(text.contains("AllowedIPs = 0.0.0.0/0, ::/0"))
        assertTrue(text.contains("Endpoint = 162.159.192.1:2408"))
        assertTrue(text.contains("PersistentKeepalive = 25"))
    }

    @Test
    fun configSkipsEmptyV6() {
        val text = WgConfig.build(account.copy(addressV6 = ""), "188.114.96.1")
        assertTrue(text.contains("Address = 172.16.0.2/32"))
        assertTrue(!text.contains("/128"))
        assertTrue(text.contains("Endpoint = 188.114.96.1:2408"))
    }

    @Test
    fun configHonoursAnAlternatePortAndRedactsTheKey() {
        val text = WgConfig.build(account, "162.159.192.1", 500)
        assertTrue(text.contains("Endpoint = 162.159.192.1:500"))
        val redacted = WgConfig.redact(text)
        assertTrue(redacted.contains("PrivateKey = <redacted>"))
        assertTrue(!redacted.contains(account.privateKey))
    }

    @Test
    fun clockSwitchesShapeAtOneHour() {
        assertEquals("0:07", Endpoints.clock(7))
        assertEquals("59:59", Endpoints.clock(3599))
        assertEquals("1:00:00", Endpoints.clock(3600))
        assertEquals("2:03:04", Endpoints.clock(7384))
    }

    @Test
    fun bytesUsesUnitBoundaries() {
        assertEquals("900 B", Endpoints.bytes(900))
        assertEquals("1.0 KB", Endpoints.bytes(1024))
        assertEquals("1.0 MB", Endpoints.bytes(1024L * 1024))
    }

    @Test
    fun unknownHostFallsBackToAutomatic() {
        assertEquals(Endpoints.automatic, Endpoints.byHost("10.0.0.1"))
        assertEquals("188.114.97.1", Endpoints.byHost("188.114.97.1").host)
    }
}

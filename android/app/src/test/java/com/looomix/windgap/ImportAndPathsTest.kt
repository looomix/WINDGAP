package com.looomix.windgap

import com.looomix.windgap.core.ConfigImport
import com.looomix.windgap.core.Endpoints
import com.looomix.windgap.core.Paths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ImportAndPathsTest {

    private val wgQuick = """
        [Interface]
        PrivateKey = AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=
        Address = 172.16.0.2/32, 2606:4700:110:8e1f:c07:2518:befb:5c19/128
        DNS = 1.1.1.1
        MTU = 1280

        [Peer]
        PublicKey = bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=
        AllowedIPs = 0.0.0.0/0, ::/0
        Endpoint = 162.159.192.1:2408
    """.trimIndent()

    @Test
    fun wgQuickTextBecomesAnIdentity() {
        val a = ConfigImport.parse(wgQuick)!!
        assertEquals("172.16.0.2", a.addressV4)
        assertEquals("2606:4700:110:8e1f:c07:2518:befb:5c19", a.addressV6)
        assertEquals("162.159.192.1", a.endpointHost)
        assertEquals(44, a.privateKey.length)
        // The public half is derived, so an imported device is a first-class identity.
        assertEquals(44, a.publicKey.length)
    }

    @Test
    fun bracketedIpv6HostAndDnsNameBothSurvive() {
        assertEquals("2606:4700:d0::1", ConfigImport.hostOf("[2606:4700:d0::1]:2408"))
        assertEquals("engage.cloudflareclient.com", ConfigImport.hostOf("engage.cloudflareclient.com:2408"))
        assertEquals("162.159.192.1", ConfigImport.hostOf("162.159.192.1"))
        assertNull(ConfigImport.hostOf(""))
    }

    @Test
    fun brokenInputIsRejectedInsteadOfGuessed() {
        assertNull(ConfigImport.parse("hello"))
        assertNull(ConfigImport.parse("[Interface]\nPrivateKey = short\n"))
        assertNull(ConfigImport.parse(""))
    }

    @Test
    fun exportedJsonRoundTrips() {
        val a = ConfigImport.parse(wgQuick)!!
        val again = ConfigImport.parse(a.toJson().toString())!!
        assertEquals(a.privateKey, again.privateKey)
        assertEquals(a.peerPublicKey, again.peerPublicKey)
    }

    @Test
    fun planSweepsDefaultPortBeforeWidening() {
        val plan = Paths.plan("162.159.192.1", preferred = null, limit = 8)
        assertEquals(8, plan.size)
        val hosts = plan.map { it.first }.distinct().size
        assertTrue(plan.take(hosts).all { it.second == 2408 })
        assertEquals(plan.size, plan.distinct().size)
    }

    @Test
    fun planPutsTheLastGoodPathFirst() {
        val preferred = "188.114.96.1" to 500
        val plan = Paths.plan(Endpoints.automatic.host, preferred)
        assertEquals(preferred, plan.first())
    }

    @Test
    fun planNeverExceedsTheProbeBudget() {
        val plan = Paths.plan(Endpoints.automatic.host, null)
        assertTrue(plan.size <= Paths.MAX)
    }
}

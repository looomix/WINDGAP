package com.looomix.windgap

import com.looomix.windgap.core.WarpRegistrar
import com.looomix.windgap.core.WgConfig
import com.wireguard.config.Config as WgTunnelConfig
import java.io.BufferedReader
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pins the two response shapes the WARP register endpoint actually returns.
 * The flat one is what a normal 200 looks like today; the enveloped one is
 * what older gateways and every error reply look like. Mixing them up was the
 * cause of "No value for result" on device, so both stay covered.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WarpRegistrarTest {

    private val flat = """
        {
          "id": "0696bfda-0088-4c12-82b7-30e1da398943",
          "type": "a",
          "model": "Android",
          "name": "",
          "key": "LpqmYbr45RdV5smh7t1uCcWICG6ijsY5pSKzxvj9DBc=",
          "account": {"id": "a0e6ae74-8ce9-43b3-94c4-ee903b6b3b02", "license": "5082zets-A1u3hb82-09eSc2h7"},
          "token": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
          "config": {
            "client_id": "I4UE",
            "peers": [{
              "public_key": "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=",
              "endpoint": {"v4": "162.159.192.5:0", "host": "engage.cloudflareclient.com:2408", "ports": [2408, 500]}
            }],
            "interface": {"addresses": {"v4": "172.16.0.2", "v6": "2606:4700:110:8e1f:c07:2518:befb:5c19"}}
          }
        }
    """.trimIndent()

    private val enveloped = """
        {"result": {"id": "device-1", "token": "tok-1", "config": {
          "peers": [{"public_key": "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="}],
          "interface": {"addresses": {"v4": "172.16.0.2", "v6": ""}}
        }}, "success": true, "errors": [], "messages": []}
    """.trimIndent()

    private val rejected = """
        {"result": null, "success": false,
         "errors": [{"code": 1001, "message": "Invalid public key"}], "messages": []}
    """.trimIndent()

    @Test
    fun flatResponseParses() {
        val a = WarpRegistrar.parseResponse(flat, "priv", "pub", "162.159.192.1")
        assertEquals("bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=", a.peerPublicKey)
        assertEquals("172.16.0.2", a.addressV4)
        assertEquals("2606:4700:110:8e1f:c07:2518:befb:5c19", a.addressV6)
        assertEquals("0696bfda-0088-4c12-82b7-30e1da398943", a.accountId)
        assertEquals("priv", a.privateKey)
        // The reply's endpoint is preferred over the hard-coded default; the
        // ":0" port on v4 is Cloudflare's "use the default port" marker.
        assertEquals("162.159.192.5", a.endpointHost)
        assertEquals(listOf(2408, 500), a.endpointPorts)
    }

    @Test
    fun envelopedResponseParses() {
        val a = WarpRegistrar.parseResponse(enveloped, "priv", "pub", "188.114.96.1")
        assertEquals("bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=", a.peerPublicKey)
        assertEquals("device-1", a.accountId)
        assertEquals("188.114.96.1", a.endpointHost)
    }

    @Test
    fun errorResponseCarriesServerReason() {
        val e = runCatching { WarpRegistrar.parseResponse(rejected, "priv", "pub", "162.159.192.1") }
            .exceptionOrNull()
        assertTrue(e is IllegalStateException)
        assertTrue(e!!.message!!.contains("1001"))
        assertTrue(e.message!!.contains("Invalid public key"))
    }

    @Test
    fun foreignPeerKeyIsRefused() {
        val tampered = flat.replace(
            "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=",
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        )
        val e = runCatching { WarpRegistrar.parseResponse(tampered, "priv", "pub", "162.159.192.1") }
            .exceptionOrNull()
        assertTrue(e is IllegalStateException)
        assertTrue(e!!.message!!.contains("中间人"))
    }

    @Test
    fun missingConfigIsReportedNotSwallowed() {
        val e = runCatching { WarpRegistrar.parseResponse("""{"id":"x"}""", "p", "p", "h") }
            .exceptionOrNull()
        assertTrue(e is IllegalStateException)
        assertTrue(e!!.message!!.contains("config"))
    }

    /**
     * The registration reply has to survive all the way into the tunnel
     * backend's own parser: a key of the wrong length or a malformed endpoint
     * fails there, not here, and only on the device.
     */
    @Test
    fun parsedAccountBecomesAConfigTheBackendAccepts() {
        val a = WarpRegistrar.parseResponse(
            flat,
            "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
            "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA=",
            "162.159.192.1",
        )
        val text = WgConfig.build(a, "162.159.192.1")
        val config = WgTunnelConfig.parse(BufferedReader(StringReader(text)))
        assertEquals(1280, config.`interface`.mtu.get())
        assertEquals(1, config.peers.size)
        assertEquals("bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=", config.peers.first().publicKey.toBase64())
        assertTrue(config.`interface`.addresses.map { it.toString() }.contains("172.16.0.2/32"))
    }
}

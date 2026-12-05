package com.looomix.windgap

import com.looomix.windgap.core.AppSplit
import com.looomix.windgap.core.CoreRequest
import com.looomix.windgap.core.KernelMode
import com.looomix.windgap.core.KernelOptions
import com.looomix.windgap.core.KernelTransport
import com.looomix.windgap.core.MasqueAccount
import com.looomix.windgap.core.WarpAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The UI process and the `:core` process do not share SharedPreferences, so the
 * transport the user picked travels as this file. A field lost in the round
 * trip shows up on a device as "the app ignored my choice" — which is exactly
 * how a stale `masque-h2` config kept being started after every switch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CoreRequestTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val account = WarpAccount(
        privateKey = "A".repeat(43) + "=",
        publicKey = "A".repeat(43) + "=",
        peerPublicKey = "B".repeat(43) + "=",
        addressV4 = "172.16.0.2/32",
        addressV6 = "2606:4700:110:8a1::2/128",
        accountId = "abc12345",
        endpointHost = "162.159.192.1",
    )

    private val masque = MasqueAccount(
        privateKeyDer = "MHcCAQEEIA==",
        peerPublicKeyDer = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE",
        addressV4 = "172.16.0.2",
        addressV6 = "2606:4700:110:8a1::3",
        accountId = "masque01",
        token = "t",
    )

    @Test
    fun everyOptionSurvivesTheProcessBoundary() {
        val options = KernelOptions(
            proxyPort = 7891,
            allowLan = true,
            ipv6 = true,
            mode = KernelMode.CN_DIRECT,
            directDomains = listOf("example.cn"),
            proxyDomains = listOf("example.com"),
            transport = KernelTransport.MASQUE_MM,
            customDns = listOf("9.9.9.9"),
            publishDns = false,
            dnsLeak = false,
            masque = masque,
            masqueInner = masque.copy(accountId = "masque02"),
            inner = account,
            appSplit = AppSplit.EXCEPT,
            splitApps = setOf("com.example.app"),
        )
        val dir = tmp.newFolder()
        CoreRequest.write(dir, CoreRequest(account, options, "162.159.198.2"))

        val back = CoreRequest.read(dir)
        assertNotNull(back)
        assertEquals("162.159.198.2", back!!.host)
        assertEquals(account.accountId, back.account.accountId)
        assertEquals(options, back.options)
    }

    @Test
    fun aMissingFileIsNotAnError() {
        assertEquals(null, CoreRequest.read(tmp.newFolder()))
    }
}

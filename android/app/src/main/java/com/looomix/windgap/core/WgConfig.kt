package com.looomix.windgap.core

/**
 * Builds the wg-quick text the tunnel backend parses. Kept as a string rather
 * than an object graph so a failed connection can log the config verbatim, with
 * the private key the only field redacted at the call site.
 */
object WgConfig {

    fun build(account: WarpAccount, host: String): String {
        val addresses = buildList {
            add("${account.addressV4}/32")
            if (account.addressV6.isNotBlank()) add("${account.addressV6}/128")
        }.joinToString(", ")

        return """
            [Interface]
            PrivateKey = ${account.privateKey}
            Address = $addresses
            DNS = 1.1.1.1, 1.0.0.1
            MTU = 1280

            [Peer]
            PublicKey = ${account.peerPublicKey}
            AllowedIPs = 0.0.0.0/0, ::/0
            Endpoint = $host:2408
            PersistentKeepalive = 25
        """.trimIndent()
    }
}

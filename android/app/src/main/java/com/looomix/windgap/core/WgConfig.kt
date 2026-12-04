package com.looomix.windgap.core

/**
 * Builds the wg-quick text the tunnel backend parses. Kept as a string rather
 * than an object graph so a failed attempt can log it verbatim — [redact] is the
 * only path a config takes into the log ring.
 */
object WgConfig {

    fun build(account: WarpAccount, host: String, port: Int = 2408): String {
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
            Endpoint = $host:$port
            PersistentKeepalive = 25
        """.trimIndent()
    }

    /** Same text with the key masked, safe to put in the log ring. */
    fun redact(text: String): String = text.replace(KEY_LINE, "PrivateKey = <redacted>")

    private val KEY_LINE = Regex("(?m)^PrivateKey\\s*=.*$")
}

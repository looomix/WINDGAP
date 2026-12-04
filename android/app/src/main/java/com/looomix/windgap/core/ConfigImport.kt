package com.looomix.windgap.core

import com.wireguard.crypto.Key
import com.wireguard.crypto.KeyPair
import org.json.JSONObject

/**
 * Brings an identity in from outside the app.
 *
 * This exists because registration is a single point of failure: the register
 * endpoint is the one host a hostile network can block without breaking anything
 * else it needs. With import, a device registered once — on the desktop build, on
 * a hotel Wi-Fi, on a friend's phone — can be reused here forever.
 *
 * Accepts the wg-quick text the desktop version already speaks, and this app's
 * own exported JSON.
 */
object ConfigImport {

    fun parse(text: String): WarpAccount? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("{")) parseJson(trimmed) else parseWgQuick(trimmed)
    }

    private fun parseJson(text: String): WarpAccount? {
        val raw = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return WarpAccount.fromJson(raw)
    }

    private fun parseWgQuick(text: String): WarpAccount? {
        val fields = linkedMapOf<String, String>()
        text.lineSequence().forEach { raw ->
            val line = raw.substringBefore('#').substringBefore(';').trim()
            if (line.isEmpty() || line.startsWith("[")) return@forEach
            val eq = line.indexOf('=')
            if (eq <= 0) return@forEach
            fields[line.substring(0, eq).trim().lowercase()] = line.substring(eq + 1).trim()
        }

        val privateKey = fields["privatekey"] ?: return null
        val peerKey = fields["publickey"] ?: return null
        if (!Keys.looksValid(privateKey) || !Keys.looksValid(peerKey)) return null

        val (v4, v6) = splitAddresses(fields["address"])
        val host = hostOf(fields["endpoint"]) ?: Endpoints.automatic.host

        return WarpAccount(
            privateKey = privateKey,
            publicKey = publicKeyOf(privateKey),
            peerPublicKey = peerKey,
            addressV4 = v4,
            addressV6 = v6,
            accountId = "",
            endpointHost = host,
        )
    }

    /** "172.16.0.2/32, 2606:4700::1/128" → v4 and v6 without their prefix length. */
    internal fun splitAddresses(value: String?): Pair<String, String> {
        if (value.isNullOrBlank()) return "172.16.0.2" to ""
        var v4 = ""
        var v6 = ""
        value.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { item ->
            val bare = item.substringBefore('/')
            when {
                bare.contains(':') && v6.isEmpty() -> v6 = bare
                bare.contains('.') && v4.isEmpty() -> v4 = bare
            }
        }
        return (v4.ifBlank { "172.16.0.2" }) to v6
    }

    /** "162.159.192.1:2408" / "[2606::1]:2408" / "engage.cloudflareclient.com:2408" */
    internal fun hostOf(endpoint: String?): String? {
        val value = endpoint?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            value.startsWith("[") -> value.substringAfter('[').substringBefore(']')
            value.count { it == ':' } == 1 -> value.substringBefore(':')
            else -> value
        }
    }

    private fun publicKeyOf(privateKey: String): String = runCatching {
        KeyPair(Key.fromBase64(privateKey)).publicKey.toBase64()
    }.getOrDefault("")
}

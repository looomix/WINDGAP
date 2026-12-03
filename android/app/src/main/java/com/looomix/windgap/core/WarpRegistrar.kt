package com.looomix.windgap.core

import com.wireguard.crypto.KeyPair
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Registers a device with Cloudflare's WARP API — the same call the official
 * client makes on first launch. The response carries the server's public key,
 * the addresses handed to this device and the client id WARP uses to recognise
 * it, which is everything the WireGuard config needs.
 *
 * Stateless; call it on an IO dispatcher.
 */
object WarpRegistrar {

    private const val REGISTER_URL = "https://api.cloudflareclient.com/v0a2158/reg"
    private const val USER_AGENT = "okhttp/3.12.1"
    private const val CLIENT_VERSION = "a-6.30-3189"

    fun register(endpointHost: String = Endpoints.automatic.host): WarpAccount {
        val keyPair = KeyPair()
        val body = JSONObject().apply {
            put("key", keyPair.publicKey.toBase64())
            put("install_id", "")
            put("fcm_token", "")
            put("tos", isoTimestamp())
            put("model", "Android")
            put("type", "Android")
            put("locale", "zh_CN")
        }

        val conn = (URL(REGISTER_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 20_000
            doInput = true
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("CF-Client-Version", CLIENT_VERSION)
            setRequestProperty("Accept", "application/json")
        }

        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.let { stream ->
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                }
                ?: ""
            if (code !in 200..299) {
                throw IllegalStateException("注册失败 HTTP $code ${text.take(160)}")
            }
            return parse(text, keyPair, endpointHost)
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(text: String, keyPair: KeyPair, endpointHost: String): WarpAccount {
        val root = JSONObject(text)
        val result = root.getJSONObject("result")
        val config = result.getJSONObject("config")
        val iface = config.getJSONObject("interface")
        val addresses = iface.optJSONObject("addresses") ?: JSONObject()
        val peer = config.getJSONArray("peers").getJSONObject(0)

        return WarpAccount(
            privateKey = keyPair.privateKey.toBase64(),
            publicKey = keyPair.publicKey.toBase64(),
            peerPublicKey = peer.getString("public_key"),
            addressV4 = addresses.optString("v4").ifBlank { "172.16.0.2" },
            addressV6 = addresses.optString("v6"),
            accountId = result.optString("id"),
            token = result.optString("token"),
            endpointHost = endpointHost,
        )
    }

    private fun isoTimestamp(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }
}

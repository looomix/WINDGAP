package com.looomix.windgap.core

import com.wireguard.crypto.KeyPair
import org.json.JSONException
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

    /**
     * WARP's own peer key. Every registration reply carries it, and the transport
     * is otherwise a plain "trust whatever key the server sent" handshake — so a
     * tampered reply could point the tunnel at a third party. Pinning it turns
     * that into a hard failure instead of a silent reroute.
     */
    private const val WARP_PEER_KEY = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="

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
            return try {
                parseResponse(text, keyPair.privateKey.toBase64(), keyPair.publicKey.toBase64(), endpointHost)
            } catch (e: JSONException) {
                throw IllegalStateException("注册响应无法解析：${text.take(160)}", e)
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Two shapes come back from this API depending on which gateway answers:
     * the flat device object (`id`/`token`/`config` at the top level) and the
     * enveloped one (`{"result": {...}}`). Errors always arrive enveloped with
     * `success: false`, so they are reported before the shape is guessed.
     */
    internal fun parseResponse(
        text: String,
        privateKey: String,
        publicKey: String,
        endpointHost: String,
    ): WarpAccount {
        val root = JSONObject(text)
        if (root.has("success") && !root.optBoolean("success", true)) {
            val detail = root.optJSONArray("errors")?.let { errors ->
                (0 until errors.length()).mapNotNull { i ->
                    errors.optJSONObject(i)?.let { "${it.optInt("code")} ${it.optString("message")}".trim() }
                }.joinToString("；")
            }.orEmpty()
            throw IllegalStateException("注册被拒绝：${detail.ifBlank { text.take(160) }}")
        }
        val node = root.optJSONObject("result") ?: root

        val config = node.optJSONObject("config")
            ?: throw IllegalStateException("注册响应里没有 config：${text.take(160)}")
        val addresses = config.optJSONObject("interface")?.optJSONObject("addresses") ?: JSONObject()
        val peer = config.optJSONArray("peers")?.optJSONObject(0)
            ?: throw IllegalStateException("注册响应里没有 peer：${text.take(160)}")

        val peerKey = peer.getString("public_key")
        if (peerKey != WARP_PEER_KEY) {
            throw IllegalStateException("服务端公钥不是 WARP 的，已中止连接（可能的中间人）：$peerKey")
        }

        // The reply names this device's own endpoint (anycast host:port) and the
        // ports it may dial. Prefer what it said over the built-in sweep, so an
        // edge change is followed automatically instead of by hard-coded lists.
        val endpoint = peer.optJSONObject("endpoint")
        val endpointV4 = endpoint?.optString("v4").orEmpty()
        val endpointName = endpoint?.optString("host").orEmpty()
        val ports = endpoint?.optJSONArray("ports")?.ints().orEmpty()

        // v4 is an IP literal (no DNS round-trip); the host name is the fallback.
        val resolvedHost = Endpoints.hostOnly(endpointV4)
            ?: Endpoints.hostOnly(endpointName)
            ?: endpointHost

        return WarpAccount(
            privateKey = privateKey,
            publicKey = publicKey,
            peerPublicKey = peerKey,
            addressV4 = addresses.optString("v4").ifBlank { "172.16.0.2" },
            addressV6 = addresses.optString("v6"),
            accountId = node.optString("id").ifBlank { node.optJSONObject("account")?.optString("id").orEmpty() },
            endpointHost = resolvedHost,
            endpointPorts = ports,
        )
    }

    private fun isoTimestamp(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }
}

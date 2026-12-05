package com.looomix.windgap.core

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * A WARP device enrolled for MASQUE instead of WireGuard.
 *
 * The tunnel is still Cloudflare's, but the credential is different: an ECDSA
 * P-256 client certificate presented over TLS, plus the edge's own P-256 public
 * key to pin it. WireGuard keys are curve25519 and cannot be reused here, so a
 * MASQUE run needs its own registration — the second request of the enrolment
 * (`PATCH /reg/{id}`) is what swaps the device from `tunnel_type: wireguard` to
 * `tunnel_type: masque` and replaces the key with the EC one.
 *
 * [privateKeyDer] and [peerPublicKeyDer] are base64 of DER, which is the shape
 * the core's `masque` outbound parses (`x509.ParseECPrivateKey` and
 * `x509.ParsePKIXPublicKey`); Cloudflare answers with the peer key as PEM, so it
 * is unwrapped once at registration instead of on every connect.
 */
data class MasqueAccount(
    val privateKeyDer: String,
    val peerPublicKeyDer: String,
    val addressV4: String,
    val addressV6: String,
    val accountId: String,
    val token: String,
    val endpoint: String = DEFAULT_ENDPOINT,
    /** Ports the MASQUE enrolment listed; empty means the built-in set. */
    val endpointPorts: List<Int> = emptyList(),
) {

    fun toJson(): JSONObject = JSONObject().apply {
        put("private_key_der", privateKeyDer)
        put("peer_public_key_der", peerPublicKeyDer)
        put("address_v4", addressV4)
        put("address_v6", addressV6)
        put("account_id", accountId)
        put("token", token)
        put("endpoint", endpoint)
        put("endpoint_ports", org.json.JSONArray(endpointPorts))
    }

    companion object {
        /** Any of the edge's MASQUE addresses; the pools are 162.159.198.1/32 and .2/32. */
        const val DEFAULT_ENDPOINT = "162.159.198.2"

        /** The SNI Cloudflare's MASQUE listener answers on. */
        const val SNI = "consumer-masque.cloudflareclient.com"

        fun fromJson(o: JSONObject): MasqueAccount? = runCatching {
            val priv = o.getString("private_key_der")
            val peer = o.getString("peer_public_key_der")
            if (priv.isBlank() || peer.isBlank()) return null
            MasqueAccount(
                privateKeyDer = priv,
                peerPublicKeyDer = peer,
                addressV4 = o.optString("address_v4").ifBlank { "172.16.0.2" },
                addressV6 = o.optString("address_v6"),
                accountId = o.optString("account_id"),
                token = o.optString("token"),
                endpoint = o.optString("endpoint").ifBlank { DEFAULT_ENDPOINT },
                endpointPorts = o.optJSONArray("endpoint_ports")?.ints() ?: emptyList(),
            )
        }.getOrNull()
    }
}

/**
 * Enrols a MASQUE device. Same API as [WarpRegistrar], different body: the
 * first call must still look like a stock WireGuard client (Cloudflare checks
 * the shape of the key), and only the second call — authenticated with the
 * token from the first — is allowed to switch the device to MASQUE.
 *
 * Stateless; call it on an IO dispatcher.
 */
object MasqueRegistrar {

    private const val REGISTER_URL = "https://api.cloudflareclient.com/v0a4471/reg"
    private const val USER_AGENT = "WARP for Android"
    private const val CLIENT_VERSION = "a-6.35-4471"

    /**
     * The first call has to look like a stock WireGuard enrolment, and the key in
     * it must be *fresh*: Cloudflare answers `1001 Invalid public key` when the
     * key is already attached to a device, which is exactly what happens if the
     * identity this install already uses is sent again. The throwaway key is
     * never used afterwards — the real credential is the EC pair below.
     */
    fun register(): MasqueAccount {
        val generated = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()

        val privateDer = base64(ecPrivateKeyToSec1(generated.private.encoded))
        val publicDer = base64(generated.public.encoded)

        // A key Cloudflare already knows comes back as 1001; one retry with a
        // fresh one costs nothing and covers a device that was enrolled on a
        // previous install of this app.
        val first = runCatching { enrolPlaceholder() }
            .getOrElse { error ->
                if (error.message?.contains("1001") == true) enrolPlaceholder() else throw error
            }

        val id = first.optString("id")
        val token = first.optString("token")
        check(id.isNotBlank() && token.isNotBlank()) { "MASQUE 注册响应缺少 id 或 token" }

        val enrolled = post(
            method = "PATCH",
            url = "$REGISTER_URL/$id",
            token = token,
            body = JSONObject().apply {
                put("key", publicDer)
                put("key_type", "secp256r1")
                put("tunnel_type", "masque")
                put("name", "windgap")
            },
        )

        val device = enrolled.optJSONObject("result") ?: enrolled
        val config = device.optJSONObject("config") ?: JSONObject()
        val peer = config.optJSONArray("peers")?.optJSONObject(0)
            ?: error("MASQUE 注册响应缺少 peers")
        val peerPem = peer.optString("public_key")
        check(peerPem.isNotBlank()) { "MASQUE 注册响应缺少边缘公钥" }
        val addresses = config.optJSONObject("interface")
            ?.optJSONObject("addresses")
        val endpointObj = peer.optJSONObject("endpoint")
        val endpointPorts = endpointObj?.optJSONArray("ports")?.ints().orEmpty()

        return MasqueAccount(
            privateKeyDer = privateDer,
            peerPublicKeyDer = base64(pemToDer(peerPem)),
            addressV4 = addresses?.optString("v4").orEmpty().ifBlank { "172.16.0.2" },
            addressV6 = addresses?.optString("v6").orEmpty(),
            accountId = id,
            token = token,
            endpointPorts = endpointPorts,
        )
    }

    /** First enrolment: a stock WireGuard-shaped device, throwaway key and all. */
    private fun enrolPlaceholder(): JSONObject {
        val placeholder = com.wireguard.crypto.KeyPair().publicKey.toBase64()
        return post(
            method = "POST",
            url = REGISTER_URL,
            token = null,
            body = JSONObject().apply {
                put("key", placeholder)
                put("install_id", "")
                put("fcm_token", "")
                put("tos", isoTimestamp())
                put("model", "PC")
                put("serial_number", base64(ByteArray(8) { (it + 48).toByte() }))
                put("os_version", "10")
                put("key_type", "curve25519")
                put("tunnel_type", "wireguard")
                put("locale", "en_US")
            },
        )
    }

    private fun post(method: String, url: String, token: String?, body: JSONObject): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 20_000
            doInput = true
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("CF-Client-Version", CLIENT_VERSION)
            setRequestProperty("Accept", "application/json")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.let { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("MASQUE 注册失败 HTTP $code ${text.take(160)}")
            }
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun base64(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(bytes)

    /**
     * `Key.getEncoded()` on an EC private key is PKCS#8, while the core asks for
     * SEC1 (`x509.MarshalECPrivateKey` is what produced the desktop key). The
     * PKCS#8 wrapper is a fixed prefix around the SEC1 blob, so unwrap it by
     * walking the outer SEQUENCE: version INTEGER, algorithm SEQUENCE, then the
     * OCTET STRING that holds SEC1.
     */
    internal fun ecPrivateKeyToSec1(pkcs8: ByteArray): ByteArray {
        // PKCS#8 ::= SEQUENCE { INTEGER version, SEQUENCE algorithm,
        //                       OCTET STRING privateKey [, ...] }
        // Every field has to be stepped over *with its content*; skipping only
        // the length bytes lands on the algorithm's first OID and fails with
        // "PKCS#8 缺少算法标识" on every real device.
        var i = 0
        require(pkcs8.size > 32 && pkcs8[0].toInt() and 0xFF == 0x30) { "PKCS#8 不是 SEQUENCE" }
        i++
        i += derLength(pkcs8, i).second
        require(pkcs8[i].toInt() and 0xFF == 0x02) { "PKCS#8 缺少版本号" }
        i = skipField(pkcs8, i)
        require(pkcs8[i].toInt() and 0xFF == 0x30) { "PKCS#8 缺少算法标识" }
        i = skipField(pkcs8, i)
        require(pkcs8[i].toInt() and 0xFF == 0x04) { "PKCS#8 缺少私钥 OCTET STRING" }
        val (len, sizeBytes) = derLength(pkcs8, i + 1)
        val from = i + 1 + sizeBytes
        val inner = pkcs8.copyOfRange(from, from + len)

        // The inner ECPrivateKey is provider-dependent: Android's Conscrypt
        // omits the optional `[0] parameters` field because the curve already
        // lives in the AlgorithmIdentifier above it, and Go's x509 parser then
        // answers "unknown elliptic curve" and the core refuses the config.
        // Rebuild the structure with the curve named explicitly instead of
        // trusting the provider.
        return encodeSec1(readScalar(inner))
    }

    /** Extracts D from ECPrivateKey ::= SEQUENCE { INTEGER 1, OCTET STRING D, ... }. */
    private fun readScalar(inner: ByteArray): ByteArray {
        require(inner.size > 8 && inner[0].toInt() and 0xFF == 0x30) { "ECPrivateKey 不是 SEQUENCE" }
        var i = 1
        i += derLength(inner, i).second
        require(inner[i].toInt() and 0xFF == 0x02) { "ECPrivateKey 缺少版本号" }
        i = skipField(inner, i)
        require(inner[i].toInt() and 0xFF == 0x04) { "ECPrivateKey 缺少私钥" }
        val (len, sizeBytes) = derLength(inner, i + 1)
        val from = i + 1 + sizeBytes
        val raw = inner.copyOfRange(from, from + len)
        require(raw.size in 1..32) { "P-256 私钥长度异常：${raw.size}" }
        // Left-pad to the fixed field width the core expects.
        return ByteArray(32 - raw.size) + raw
    }

    /** SEC1 with an explicit prime256v1 OID; 51 bytes, single-byte length. */
    private fun encodeSec1(scalar: ByteArray): ByteArray {
        require(scalar.size == 32) { "P-256 私钥固定 32 字节" }
        val body = byteArrayOf(
            0x02, 0x01, 0x01, // version
            0x04, 0x20, // OCTET STRING, 32 bytes
        ) + scalar + byteArrayOf(
            0xA0.toByte(), 0x0A, // [0] parameters
        ) + P256_OID
        return byteArrayOf(0x30, body.size.toByte()) + body
    }

    /** Index just past the field that starts at [at]. */
    private fun skipField(buf: ByteArray, at: Int): Int {
        val (len, sizeBytes) = derLength(buf, at + 1)
        return at + 1 + sizeBytes + len
    }

    private val P256_OID = byteArrayOf(
        0x06, 0x08, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07,
    )

    /** Returns (length, bytesUsedByTheLengthField), length starts at [at]. */
    private fun derLength(buf: ByteArray, at: Int): Pair<Int, Int> {
        val first = buf[at].toInt() and 0xFF
        if (first < 0x80) return first to 1
        val count = first and 0x7F
        var len = 0
        for (k in 0 until count) len = (len shl 8) or (buf[at + 1 + k].toInt() and 0xFF)
        return len to count + 1
    }

    /** Cloudflare hands the edge key back as PEM; DER is what the core parses. */
    internal fun pemToDer(pem: String): ByteArray {
        val body = pem.lineSequence()
            .filterNot { it.startsWith("-----") || it.isBlank() }
            .joinToString("")
        return Base64.getDecoder().decode(body)
    }

    private fun isoTimestamp(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }
}

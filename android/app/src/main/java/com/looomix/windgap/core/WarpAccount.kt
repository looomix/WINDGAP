package com.looomix.windgap.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * What Cloudflare hands back at registration. The private key is this device's
 * only credential: it is stored in private SharedPreferences, never logged, and
 * never leaves the phone.
 */
data class WarpAccount(
    val privateKey: String,
    val publicKey: String,
    val peerPublicKey: String,
    val addressV4: String,
    val addressV6: String,
    val accountId: String,
    val endpointHost: String,
    /**
     * Ports Cloudflare listed for this device. Empty means "the built-in WARP
     * set" — old accounts predate the field and must keep working.
     */
    val endpointPorts: List<Int> = emptyList(),
) {

    fun toJson(): JSONObject = JSONObject().apply {
        put("private_key", privateKey)
        put("public_key", publicKey)
        put("peer_public_key", peerPublicKey)
        put("address_v4", addressV4)
        put("address_v6", addressV6)
        put("account_id", accountId)
        put("endpoint_host", endpointHost)
        put("endpoint_ports", JSONArray(endpointPorts))
    }

    /** Ports to probe, preferring the ones the registration returned. */
    val ports: List<Int>
        get() = endpointPorts.filter { it in 1..65535 }.ifEmpty { Endpoints.ports }

    /** A one-line identity for the settings page, never including the key. */
    val shortId: String
        get() = accountId.take(8).ifBlank { "imported" }

    companion object {
        fun fromJson(o: JSONObject): WarpAccount? = runCatching {
            val priv = o.getString("private_key")
            val pub = o.getString("public_key")
            if (!Keys.looksValid(priv) || !Keys.looksValid(pub)) return null
            WarpAccount(
                privateKey = priv,
                publicKey = pub,
                peerPublicKey = o.getString("peer_public_key"),
                addressV4 = o.optString("address_v4").ifBlank { "172.16.0.2" },
                addressV6 = o.optString("address_v6"),
                accountId = o.optString("account_id"),
                endpointHost = o.optString("endpoint_host").ifBlank { Endpoints.automatic.host },
                endpointPorts = o.optJSONArray("endpoint_ports")?.ints() ?: emptyList(),
            )
        }.getOrNull()

        fun fromJson(text: String): WarpAccount? = runCatching { fromJson(JSONObject(text)) }.getOrNull()
    }
}

/** WireGuard keys are 32 bytes of base64: 44 characters ending in one pad. */
internal object Keys {
    fun looksValid(value: String): Boolean = value.length == 44 && value.endsWith("=")
}

/** Ports out of a JSON array, invalid values dropped. */
internal fun JSONArray.ints(): List<Int> =
    (0 until length()).mapNotNull { i ->
        optInt(i, -1).takeIf { it in 1..65535 }
    }

/**
 * The device identities plus display preferences, all in one private file.
 *
 * Several identities are kept on purpose: a WARP device can go bad (revoked,
 * rate-limited by the registration API, or simply slow from this network) and
 * the cheapest recovery is to switch to another one instead of registering a
 * third while the first two are still on Cloudflare's books.
 */
class AccountStore(context: Context) {

    private val prefs = context.getSharedPreferences("windgap", Context.MODE_PRIVATE)

    fun accounts(): List<WarpAccount> {
        migrateLegacy()
        val raw = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { WarpAccount.fromJson(it) }
            }
        }.getOrDefault(emptyList())
    }

    fun load(): WarpAccount? {
        val list = accounts()
        val active = prefs.getString(KEY_ACTIVE, null)
        return list.firstOrNull { it.publicKey == active } ?: list.firstOrNull()
    }

    /** Adds or replaces the identity with the same public key, then makes it active. */
    fun save(account: WarpAccount) {
        val list = accounts().filterNot { it.publicKey == account.publicKey } + account
        write(list, account.publicKey)
    }

    /** Switches to an identity other than [wornOut]; null when there is none. */
    fun rotate(wornOut: WarpAccount): WarpAccount? {
        val next = accounts().firstOrNull { it.publicKey != wornOut.publicKey } ?: return null
        prefs.edit().putString(KEY_ACTIVE, next.publicKey).apply()
        return next
    }

    fun clear() {
        prefs.edit().remove(KEY_ACCOUNTS).remove(KEY_ACTIVE).remove(LEGACY_ACCOUNT).apply()
    }

    fun count(): Int = accounts().size

    fun theme(): String? = prefs.getString(KEY_THEME, null)

    fun setTheme(value: String) {
        prefs.edit().putString(KEY_THEME, value).apply()
    }

    fun endpoint(): String? = prefs.getString(KEY_ENDPOINT, null)

    fun setEndpoint(value: String) {
        prefs.edit().putString(KEY_ENDPOINT, value).apply()
    }

    /** Port the user insists on, overriding the sweep order. */
    fun port(): Int? = prefs.getInt(KEY_PORT, 0).takeIf { it in 1..65535 }

    fun setPort(value: Int?) {
        if (value == null || value !in 1..65535) prefs.edit().remove(KEY_PORT).apply()
        else prefs.edit().putInt(KEY_PORT, value).apply()
    }

    /** Which engine the next connect should use. */
    fun engine(): Engine = Engine.of(prefs.getString(KEY_ENGINE, null))

    fun setEngine(value: Engine) {
        prefs.edit().putString(KEY_ENGINE, value.stored).apply()
    }

    /** Routing preset handed to the core; ignored by the WARP engine. */
    fun kernelMode(): KernelMode = KernelMode.of(prefs.getString(KEY_KERNEL_MODE, null))

    fun setKernelMode(value: KernelMode) {
        prefs.edit().putString(KEY_KERNEL_MODE, value.stored).apply()
    }

    /** Mixed port the core listens on; the UI reads it back for exit probes. */
    fun proxyPort(): Int = prefs.getInt(KEY_PROXY_PORT, 7890).takeIf { it in 1024..65535 } ?: 7890

    fun setProxyPort(value: Int) {
        if (value in 1024..65535) prefs.edit().putInt(KEY_PROXY_PORT, value).apply()
    }

    fun allowLan(): Boolean = prefs.getBoolean(KEY_ALLOW_LAN, false)

    fun setAllowLan(value: Boolean) {
        prefs.edit().putBoolean(KEY_ALLOW_LAN, value).apply()
    }

    fun ipv6(): Boolean = prefs.getBoolean(KEY_IPV6, false)

    fun setIpv6(value: Boolean) {
        prefs.edit().putBoolean(KEY_IPV6, value).apply()
    }

    fun directDomains(): String = prefs.getString(KEY_DIRECT_DOMAINS, null).orEmpty()

    fun setDirectDomains(value: String) {
        prefs.edit().putString(KEY_DIRECT_DOMAINS, value).apply()
    }

    /** Wire format for the kernel engine: plain WireGuard or AmneziaWG. */
    fun transport(): KernelTransport = KernelTransport.of(prefs.getString(KEY_TRANSPORT, null))

    fun setTransport(value: KernelTransport) {
        prefs.edit().putString(KEY_TRANSPORT, value.stored).apply()
    }

    /** The MASQUE enrolment, kept apart from the WireGuard identities above. */
    fun masque(): MasqueAccount? =
        prefs.getString(KEY_MASQUE, null)?.let { MasqueAccount.fromJson(org.json.JSONObject(it)) }

    fun setMasque(value: MasqueAccount?) {
        if (value == null) prefs.edit().remove(KEY_MASQUE).apply()
        else prefs.edit().putString(KEY_MASQUE, value.toJson().toString()).apply()
    }

    /**
     * Enrolments made before 1.5.1 carry a broken SEC1 (Conscrypt omitted the
     * curve, so the core rejected it). They can never connect again, so drop
     * them once and let the next connect register fresh devices.
     */
    fun dropLegacyMasqueKeys() {
        if (prefs.getInt(KEY_MASQUE_FORMAT, 1) >= 2) return
        prefs.edit()
            .remove(KEY_MASQUE)
            .remove(KEY_MASQUE_INNER)
            .putInt(KEY_MASQUE_FORMAT, 2)
            .apply()
    }

    /** The second MASQUE enrolment: the inner layer of MASQUE in MASQUE. */
    fun masqueInner(): MasqueAccount? =
        prefs.getString(KEY_MASQUE_INNER, null)?.let { MasqueAccount.fromJson(org.json.JSONObject(it)) }

    fun setMasqueInner(value: MasqueAccount?) {
        if (value == null) prefs.edit().remove(KEY_MASQUE_INNER).apply()
        else prefs.edit().putString(KEY_MASQUE_INNER, value.toJson().toString()).apply()
    }

    /**
     * The inner identity GOOL wraps inside the outer one. Deliberately a separate
     * slot: rotating the visible identity must not silently repoint the chain.
     */
    fun inner(): WarpAccount? =
        prefs.getString(KEY_INNER, null)?.let { WarpAccount.fromJson(it) }

    fun setInner(value: WarpAccount?) {
        if (value == null) prefs.edit().remove(KEY_INNER).apply()
        else prefs.edit().putString(KEY_INNER, value.toJson().toString()).apply()
    }

    /** Resolvers the user typed; empty means Cloudflare's pair. */
    fun customDns(): String = prefs.getString(KEY_CUSTOM_DNS, null).orEmpty()

    fun setCustomDns(value: String) {
        prefs.edit().putString(KEY_CUSTOM_DNS, value).apply()
    }

    /** Whether a resolver is pushed to apps through the VPN interface. */
    fun publishDns(): Boolean = prefs.getBoolean(KEY_PUBLISH_DNS, true)

    fun setPublishDns(value: Boolean) {
        prefs.edit().putBoolean(KEY_PUBLISH_DNS, value).apply()
    }

    /** Whether :53 is intercepted inside the tunnel. */
    fun dnsLeak(): Boolean = prefs.getBoolean(KEY_DNS_LEAK, true)

    fun setDnsLeak(value: Boolean) {
        prefs.edit().putBoolean(KEY_DNS_LEAK, value).apply()
    }

    /** Per-app routing preset, enforced by VpnService before the core sees a packet. */
    fun appSplit(): AppSplit = AppSplit.of(prefs.getString(KEY_APP_SPLIT, null))

    fun setAppSplit(value: AppSplit) {
        prefs.edit().putString(KEY_APP_SPLIT, value.stored).apply()
    }

    /** Packages picked for [appSplit]; stored newline-separated, order kept. */
    fun splitApps(): Set<String> =
        (prefs.getString(KEY_SPLIT_APPS, null) ?: "")
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toCollection(LinkedHashSet())

    fun setSplitApps(value: Set<String>) {
        prefs.edit().putString(KEY_SPLIT_APPS, value.joinToString("\n")).apply()
    }

    fun proxyDomains(): String = prefs.getString(KEY_PROXY_DOMAINS, null).orEmpty()

    fun setProxyDomains(value: String) {
        prefs.edit().putString(KEY_PROXY_DOMAINS, value).apply()
    }

    /** Start the tunnel when the phone boots, without opening the app. */
    fun autoBoot(): Boolean = prefs.getBoolean(KEY_AUTO_BOOT, false)

    fun setAutoBoot(value: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_BOOT, value).apply()
    }

    /** Connect as soon as the activity starts. */
    fun autoConnect(): Boolean = prefs.getBoolean(KEY_AUTO_CONNECT, false)

    fun setAutoConnect(value: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CONNECT, value).apply()
    }

    /** Starred endpoint hosts, kept in arrival order. */
    fun favorites(): Set<String> =
        prefs.getStringSet(KEY_FAVORITES, emptySet()).orEmpty()

    fun toggleFavorite(host: String): Set<String> {
        val next = favorites().toMutableSet().apply {
            if (!add(host)) remove(host)
        }
        prefs.edit().putStringSet(KEY_FAVORITES, next).apply()
        return next
    }

    /** The endpoint and port that last carried a verified handshake. */
    fun lastPath(): Pair<String, Int>? {
        val host = prefs.getString(KEY_PATH_HOST, null) ?: return null
        return host to prefs.getInt(KEY_PATH_PORT, 2408)
    }

    fun setLastPath(host: String, port: Int) {
        prefs.edit().putString(KEY_PATH_HOST, host).putInt(KEY_PATH_PORT, port).apply()
    }

    private fun write(list: List<WarpAccount>, activePublicKey: String) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit()
            .putString(KEY_ACCOUNTS, arr.toString())
            .putString(KEY_ACTIVE, activePublicKey)
            .apply()
    }

    /** One identity per install was the old layout; lift it into the list once. */
    private fun migrateLegacy() {
        if (prefs.contains(KEY_ACCOUNTS)) return
        val legacy = prefs.getString(LEGACY_ACCOUNT, null) ?: return
        WarpAccount.fromJson(legacy)?.let { write(listOf(it), it.publicKey) }
        prefs.edit().remove(LEGACY_ACCOUNT).apply()
    }

    private companion object {
        const val KEY_ACCOUNTS = "accounts"
        const val KEY_ACTIVE = "active"
        const val LEGACY_ACCOUNT = "account"
        const val KEY_THEME = "theme"
        const val KEY_ENDPOINT = "endpoint"
        const val KEY_PORT = "port"
        const val KEY_PATH_HOST = "path_host"
        const val KEY_PATH_PORT = "path_port"
        const val KEY_ENGINE = "engine"
        const val KEY_KERNEL_MODE = "kernel_mode"
        const val KEY_PROXY_PORT = "proxy_port"
        const val KEY_ALLOW_LAN = "allow_lan"
        const val KEY_IPV6 = "ipv6"
        const val KEY_DIRECT_DOMAINS = "direct_domains"
        const val KEY_TRANSPORT = "transport"
        const val KEY_MASQUE = "masque_device"
        const val KEY_CUSTOM_DNS = "custom_dns"
        const val KEY_PUBLISH_DNS = "publish_dns"
        const val KEY_DNS_LEAK = "dns_leak"
        const val KEY_INNER = "inner_device"
        const val KEY_MASQUE_INNER = "masque_inner_device"
        private const val KEY_MASQUE_FORMAT = "masque_key_format"
        const val KEY_APP_SPLIT = "app_split"
        const val KEY_SPLIT_APPS = "split_apps"
        const val KEY_PROXY_DOMAINS = "proxy_domains"
        const val KEY_AUTO_BOOT = "auto_boot"
        const val KEY_AUTO_CONNECT = "auto_connect"
        const val KEY_FAVORITES = "favorites"
    }
}

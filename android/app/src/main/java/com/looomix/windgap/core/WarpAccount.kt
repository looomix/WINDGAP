package com.looomix.windgap.core

import android.content.Context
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
    val token: String,
    val endpointHost: String,
) {

    fun toJson(): String = JSONObject().apply {
        put("private_key", privateKey)
        put("public_key", publicKey)
        put("peer_public_key", peerPublicKey)
        put("address_v4", addressV4)
        put("address_v6", addressV6)
        put("account_id", accountId)
        put("token", token)
        put("endpoint_host", endpointHost)
    }.toString()

    companion object {
        fun fromJson(text: String): WarpAccount? = runCatching {
            val o = JSONObject(text)
            WarpAccount(
                privateKey = o.getString("private_key"),
                publicKey = o.getString("public_key"),
                peerPublicKey = o.getString("peer_public_key"),
                addressV4 = o.optString("address_v4"),
                addressV6 = o.optString("address_v6"),
                accountId = o.optString("account_id"),
                token = o.optString("token"),
                endpointHost = o.optString("endpoint_host", Endpoints.automatic.host),
            )
        }.getOrNull()
    }
}

/** The device identity plus the two display preferences, all in one private file. */
class AccountStore(context: Context) {

    private val prefs = context.getSharedPreferences("windgap", Context.MODE_PRIVATE)

    fun load(): WarpAccount? = prefs.getString(KEY_ACCOUNT, null)?.let { WarpAccount.fromJson(it) }

    fun save(account: WarpAccount) {
        prefs.edit().putString(KEY_ACCOUNT, account.toJson()).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_ACCOUNT).apply()
    }

    fun theme(): String? = prefs.getString(KEY_THEME, null)

    fun setTheme(value: String) {
        prefs.edit().putString(KEY_THEME, value).apply()
    }

    fun endpoint(): String? = prefs.getString(KEY_ENDPOINT, null)

    fun setEndpoint(value: String) {
        prefs.edit().putString(KEY_ENDPOINT, value).apply()
    }

    private companion object {
        const val KEY_ACCOUNT = "account"
        const val KEY_THEME = "theme"
        const val KEY_ENDPOINT = "endpoint"
    }
}

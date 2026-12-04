package com.looomix.windgap

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.looomix.windgap.core.AccountStore
import com.looomix.windgap.core.Engine

/**
 * Brings the tunnel back after a reboot when the user asked for it.
 *
 * Only the kernel engine can be started from here: the direct engine needs a
 * live [com.wireguard.android.backend.GoBackend] driven by the activity, while
 * the core owns everything it needs in its own service. Starting a foreground
 * service from BOOT_COMPLETED is one of the documented exemptions, so this stays
 * legal on Android 12+.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != "android.intent.action.QUICKBOOT_POWERON") return

        val store = AccountStore(context)
        if (!store.autoBoot() || store.engine() != Engine.KERNEL) return
        if (store.load() == null) return
        // A revoked or never-given consent cannot be fixed without an activity.
        val needsConsent = runCatching { VpnService.prepare(context) }.getOrNull() != null
        if (needsConsent) return

        val service = Intent(context, KernelVpnService::class.java).apply {
            this.action = KernelVpnService.ACTION_CONNECT
            putExtra(KernelVpnService.EXTRA_HOST, store.endpoint() ?: store.load()?.endpointHost)
        }
        runCatching { ContextCompat.startForegroundService(context, service) }
    }
}

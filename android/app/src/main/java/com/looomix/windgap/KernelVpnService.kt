package com.looomix.windgap

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.looomix.windgap.core.AccountStore
import com.looomix.windgap.core.AppSplitPlan
import com.looomix.windgap.core.CoreSnapshot
import com.looomix.windgap.core.CoreRequest
import com.looomix.windgap.core.CoreState
import com.looomix.windgap.core.KernelConfig
import com.looomix.windgap.core.KernelOptions
import com.looomix.windgap.core.KernelTransport
import com.looomix.windgap.core.MasqueAccount
import com.looomix.windgap.core.NestSnapshot
import com.looomix.windgap.core.NestState
import wgbridge.Wgbridge
import java.io.File

/**
 * Runs the mihomo core on a TUN descriptor this service owns.
 *
 * The descriptor has to be created here, not in the view model: only a
 * VpnService may call [Builder.establish], and the descriptor is tied to the
 * service's lifetime. mihomo then takes it over through
 * `tun.file-descriptor` and owns the packet stack from that moment on.
 *
 * This service runs in its own process (see the manifest). The core is a Go
 * runtime: a config it refuses, or a panic inside the packet stack, ends the
 * process rather than returning an error. In the UI process that is a crash the
 * user sees; in `:core` it is a dead tunnel the activity can report and retry.
 *
 * The app's own package is disallowed from the tunnel. The core's upstream
 * sockets live in this process, and a captured upstream would be routed back
 * into the interface it just came out of — the classic VPN loop.
 */
class KernelVpnService : VpnService() {

    private var descriptor: ParcelFileDescriptor? = null
    private val store by lazy { AccountStore(this) }

    /**
     * True only when *this* process called Wgbridge.start(). Calling stop() on a
     * runtime that was never initialised in this process is exactly the kind of
     * Go-side nil dereference that cannot be caught from Kotlin.
     */
    private var started = false
    private var nestStarted = false
    @Volatile private var nestWatching = false

    override fun onCreate() {
        super.onCreate()
        // A fresh process means any previously published "running" belongs to a
        // process that is gone; clear it so the UI does not wait on a tunnel
        // nobody owns. It is not an error for the *next* attempt, so nothing is
        // written into `error` here.
        if (CoreState.read(this).running) {
            CoreState.write(this, CoreSnapshot(running = false))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                stopEngine(null)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CONNECT -> {
                // A second connect while one is running means the settings
                // changed; the old interface has to go before a new one can own
                // the single VPN slot.
                if (CoreState.read(this).running) stopEngine(null)
                startEngine(intent)
            }
            // A sticky restart arrives with a null intent and has no session
            // left to restore: the descriptor died with the old process.
            null -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startEngine(intent: Intent) {
        startForeground(NOTIFICATION_ID, notification())
        try {
            // The UI process wrote this snapshot moments ago; the local store
            // may hold a stale copy (SharedPreferences is per-process).
            val request = CoreRequest.read(filesDir)
            val account = request?.account ?: store.load()
            if (account == null) {
                stopEngine("尚未注册设备，无法启动内核")
                stopSelf()
                return
            }
            val host = intent.getStringExtra(EXTRA_HOST) ?: request?.host ?: account.endpointHost
            val options = request?.options ?: KernelOptions(
                proxyPort = store.proxyPort(),
                allowLan = store.allowLan(),
                ipv6 = store.ipv6(),
                mode = store.kernelMode(),
                directDomains = KernelConfig.parseDomains(store.directDomains()),
                proxyDomains = KernelConfig.parseDomains(store.proxyDomains()),
                transport = store.transport(),
                customDns = KernelConfig.parseResolvers(store.customDns()),
                publishDns = store.publishDns(),
                dnsLeak = store.dnsLeak(),
                masque = store.masque(),
                masqueInner = store.masqueInner(),
                inner = store.inner(),
                appSplit = store.appSplit(),
                splitApps = store.splitApps(),
            )

            val nestInner = if (options.transport == KernelTransport.MASQUE_MM) options.masqueInner else null
            if (options.transport == KernelTransport.MASQUE_MM && (options.masque == null || nestInner == null)) {
                stopEngine("MASQUE in MASQUE 需要两层设备，请先注册")
                stopSelf()
                return
            }

            val builder = Builder()
                .setSession("WINDGAP")
                .setMtu(if (nestInner != null) 1280 else options.mtu)
            if (nestInner != null) {
                // The bridge forwards raw IP packets, so the interface carries
                // the address WARP actually assigned to the inner device — not
                // the 172.19.0.1 stand-in the core needs.
                val v4 = nestInner.addressV4.substringBefore('/').ifBlank { "172.16.0.2" }
                runCatching { builder.addAddress(v4, 32) }
            } else {
                // Two halves of the v4 space instead of 0/0: this keeps the LAN
                // out of the tunnel, so a printer or a NAS stays reachable even
                // before any routing rule runs.
                builder.addAddress("172.19.0.1", 30)
            }
            builder.addRoute("0.0.0.0", 1)
            builder.addRoute("128.0.0.0", 1)
            if (options.publishDns) {
                KernelConfig.resolvers(options).forEach { server ->
                    runCatching { builder.addDnsServer(server) }
                }
            }

            if (options.ipv6) {
                val v6 = (nestInner?.addressV6 ?: account.addressV6).substringBefore('/')
                if (v6.isNotBlank()) {
                    runCatching { builder.addAddress(v6, 128) }
                    runCatching { builder.addRoute("::", 1) }
                    runCatching { builder.addRoute("8000::", 1) }
                    runCatching { builder.addDnsServer("2606:4700:4700::1111") }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                // Self stays outside the tunnel in every preset: the core's own
                // WARP sockets must not be routed back into the TUN it feeds.
                runCatching { builder.addDisallowedApplication(packageName) }
                val plan = AppSplitPlan.of(packageName, options.appSplit, options.splitApps)
                plan.allowed.forEach { pkg -> runCatching { builder.addAllowedApplication(pkg) } }
                plan.blocked.forEach { pkg -> runCatching { builder.addDisallowedApplication(pkg) } }
            }

            val fd = builder.establish()
            if (fd == null) {
                stopEngine("系统没有授予 VPN 接口")
                stopSelf()
                return
            }
            descriptor = fd

            if (nestInner != null) {
                val outer = options.masque!!
                val innerV4 = nestInner.addressV4.substringBefore('/').ifBlank { "172.16.0.2" }
                val outerV4 = outer.addressV4.substringBefore('/').ifBlank { "172.16.0.2" }
                runCatching { File(filesDir, "core.log").writeText("") }
                runCatching { Wgbridge.setLogFile(File(filesDir, "core.log").absolutePath) }
                try {
                    Wgbridge.startMasqueNestLayers(
                        outer.privateKeyDer,
                        outer.peerPublicKeyDer,
                        outerV4,
                        outer.endpoint,
                        nestInner.privateKeyDer,
                        nestInner.peerPublicKeyDer,
                        innerV4,
                        nestInner.endpoint,
                        MasqueAccount.SNI,
                        fd.fd.toLong(),
                    )
                    nestStarted = true
                    NestState.clear(filesDir)
                    watchNest()
                    runCatching {
                        File(filesDir, "core.log").appendText(
                            "config: transport=masque-mm outer=${outer.accountId.take(8)} inner=${nestInner.accountId.take(8)} dns=${options.publishDns} split=${options.appSplit.stored}\n",
                        )
                    }
                } catch (t: Throwable) {
                    stopEngine("套娃启动失败：${humanize(t)}")
                    stopSelf()
                    return
                }
                CoreState.write(this, CoreSnapshot(running = true, pid = android.os.Process.myPid(), since = System.currentTimeMillis()))
                return
            }

            val config = try {
                KernelConfig.build(account, host, fd.fd, options)
            } catch (t: Throwable) {
                stopEngine("配置生成失败：${t.message ?: t.javaClass.simpleName}")
                stopSelf()
                return
            }
            // Written next to the identity so the UI process can find the mixed
            // port for its own exit probe without duplicating the setting.
            runCatching {
                File(filesDir, "core-config.yaml").writeText(config)
            }
            // Fresh run log: the tail of it is what we hand users when the
            // tunnel misbehaves.
            runCatching { File(filesDir, "core.log").writeText("") }

            writeConfigSummary(config, options)
            // Claim the state file before the core starts, so the error of a
            // previous attempt cannot be read as this one's verdict.
            CoreState.write(this, CoreSnapshot(running = false, pid = android.os.Process.myPid(), since = System.currentTimeMillis()))
            // If the core panics, the process dies and its in-memory log goes
            // with it; mirror to a file so the next launch can say why.
            runCatching { Wgbridge.setLogFile(File(filesDir, "core.log").absolutePath) }
            try {
                Wgbridge.start(config.toByteArray())
                started = true
            } catch (t: Throwable) {
                stopEngine("内核启动失败：${humanize(t)}")
                stopSelf()
                return
            }
            CoreState.write(this, CoreSnapshot(running = true, pid = android.os.Process.myPid(), since = System.currentTimeMillis()))
            watchCoreLog()
        } catch (t: Throwable) {
            stopEngine("内核异常：${humanize(t)}")
            stopSelf()
        }
    }

    /**
     * mihomo logs a dead packet device instead of returning it: the config
     * parses, the proxy port opens, the exit probe answers, and every app
     * socket is dropped. Read the core log back right after start and turn that
     * line into a visible failure instead of a tunnel that lies.
     */
    private fun watchCoreLog() {
        Thread {
            // The core answers a handshake in well under a second when it can;
            // draining three times catches the retry and the give-up line that
            // a single 1.5 s read missed, which is why the log looked empty.
            var tunFailure: String? = null
            listOf(1_200L, 3_000L, 6_000L).forEach { wait ->
                val log = runCatching {
                    Thread.sleep(wait)
                    Wgbridge.drainLogs()
                }.getOrDefault("")
                if (log.isBlank()) return@forEach
                runCatching { File(filesDir, "core.log").appendText(log.trimEnd() + "\n") }
                if (tunFailure == null) {
                    val tunError = log.lineSequence().firstOrNull { it.contains("Start TUN listening error") }
                    tunFailure = tunError?.substringAfter("error:", "")?.trim()
                }
            }
            if (!tunFailure.isNullOrBlank()) {
                stopEngine("内核 TUN 未启动：$tunFailure")
                stopSelf()
            }
        }.start()
    }

    /**
     * The bridge lives in this process, so only this process can read its nest
     * state. Poll it and publish the result to [NestState], which the UI process
     * reads. A bounded poll also caps the cost of a nest that is still dialing
     * when the UI has already given up.
     */
    private fun watchNest() {
        nestWatching = true
        Thread {
            var lastUp = false
            var lastErr = ""
            var lastIp = ""
            var lastLoc = ""
            repeat(260) { // ~65s at 250ms; the UI's budget is 60s
                if (!nestWatching) return@Thread
                val up = runCatching { Wgbridge.masqueNestUp() }.getOrDefault(false)
                val err = runCatching { Wgbridge.masqueNestError() }.getOrDefault("")
                var ip: String? = null
                var loc: String? = null
                if (up) {
                    ip = runCatching { Wgbridge.masqueNestExitIP() }.getOrDefault("").takeIf { it.isNotBlank() }
                    loc = runCatching { Wgbridge.masqueNestExitCountry() }.getOrDefault("").takeIf { it.isNotBlank() }
                }
                if (up != lastUp || err != lastErr || ip != lastIp || loc != lastLoc) {
                    NestState.write(
                        filesDir,
                        NestSnapshot(
                            up = up,
                            error = err.takeIf { it.isNotBlank() },
                            exitIp = ip,
                            exitCountry = loc,
                            since = System.currentTimeMillis(),
                        ),
                    )
                    lastUp = up
                    lastErr = err
                    lastIp = ip.orEmpty()
                    lastLoc = loc.orEmpty()
                }
                if (up) return@Thread
                Thread.sleep(250)
            }
        }.start()
    }

    /**
     * A redacted one-screen summary of what the core was actually started with.
     * Keys are cut to their first six characters: enough to tell two identities
     * apart in a bug report, useless to anyone who reads it over a shoulder.
     */
    private fun writeConfigSummary(config: String, options: KernelOptions) {
        runCatching {
            val safe = config.lineSequence().joinToString("\n") { line ->
                when {
                    line.trimStart().startsWith("private-key:") -> line.substringBefore(": ") + ": ***"
                    line.trimStart().startsWith("public-key:") -> line.substringBefore(": ") + ": ***"
                    else -> line
                }
            }
            File(filesDir, "last-config.yaml").writeText(safe)
            val outbounds = Regex("^  - name: ", RegexOption.MULTILINE).findAll(config).count()
            File(filesDir, "core.log").appendText(
                "config: transport=${options.transport.stored} outbounds=$outbounds " +
                    "dns=${options.publishDns}/${options.dnsLeak} split=${options.appSplit.stored}\n",
            )
        }
    }

    private fun stopEngine(reason: String?) {
        nestWatching = false
        runCatching { if (started) Wgbridge.stop() }
        runCatching { if (nestStarted) Wgbridge.stopMasqueNest() }
        started = false
        nestStarted = false
        NestState.clear(filesDir)
        CoreState.write(
            this,
            CoreSnapshot(running = false, error = reason, since = System.currentTimeMillis()),
        )
        closeDescriptor()
    }

    private fun closeDescriptor() {
        runCatching { descriptor?.close() }
        descriptor = null
    }

    override fun onRevoke() {
        stopEngine("VPN 授权被系统收回")
        stopSelf()
    }

    override fun onDestroy() {
        stopEngine(CoreState.read(this).error)
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "隧道状态", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        builder
            .setContentTitle("WINDGAP 内核正在运行")
            .setContentText("流量由 mihomo 接管")
            .setSmallIcon(R.drawable.ic_stat_windgap)
            .setContentIntent(open)
            .setOngoing(true)
        return builder.build()
    }

    private fun humanize(t: Throwable?): String =
        t?.message?.takeIf { it.isNotBlank() } ?: t?.javaClass?.simpleName ?: "未知错误"

    companion object {
        const val ACTION_CONNECT = "com.looomix.windgap.KERNEL_CONNECT"
        const val ACTION_DISCONNECT = "com.looomix.windgap.KERNEL_DISCONNECT"
        const val EXTRA_HOST = "host"

        private const val CHANNEL = "windgap-kernel"
        private const val NOTIFICATION_ID = 41
    }
}

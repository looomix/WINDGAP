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
import com.looomix.windgap.core.KernelConfig
import wgbridge.Wgbridge

/**
 * Runs the mihomo core on a TUN descriptor this service owns.
 *
 * The descriptor has to be created here, not in the view model: only a
 * VpnService may call [Builder.establish], and the descriptor is tied to the
 * service's lifetime. mihomo then takes it over through
 * `tun.file-descriptor` and owns the packet stack from that moment on.
 *
 * The app's own package is disallowed from the tunnel. The core's upstream
 * sockets live in this process, and a captured upstream would be routed back
 * into the interface it just came out of — the classic VPN loop.
 */
class KernelVpnService : VpnService() {

    private var descriptor: ParcelFileDescriptor? = null
    private val store by lazy { AccountStore(this) }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                stopEngine()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CONNECT -> {
                if (!running) startEngine(intent)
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
        val account = store.load()
        if (account == null) {
            lastError = "尚未注册设备，无法启动内核"
            stopSelf()
            return
        }
        val host = intent.getStringExtra(EXTRA_HOST) ?: account.endpointHost
        val port = intent.getIntExtra(EXTRA_PORT, 2408)
        // The preset lives in the store next to the identity: the service may
        // outlive the activity that started it, and an intent extra would then
        // be the only copy of a user choice.
        val mode = store.kernelMode()

        startForeground(NOTIFICATION_ID, notification())
        val builder = Builder()
            .setSession("WINDGAP 内核")
            .setMtu(1500)
            .addAddress("172.19.0.1", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")
            .addDnsServer("1.0.0.1")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            runCatching { builder.addDisallowedApplication(packageName) }
        }

        val fd = runCatching { builder.establish() }.getOrNull()
        if (fd == null) {
            lastError = "系统没有授予 VPN 接口"
            stopSelf()
            return
        }
        descriptor = fd

        val config = runCatching {
            KernelConfig.build(account, host, port, fd.fd, mode)
        }.getOrElse {
            lastError = "配置生成失败：${it.message}"
            closeDescriptor()
            stopSelf()
            return
        }

        val started = runCatching { Wgbridge.start(config.toByteArray()) }
        if (started.isFailure) {
            lastError = "内核启动失败：${humanize(started.exceptionOrNull())}"
            closeDescriptor()
            stopSelf()
            return
        }
        lastError = null
        running = true
    }

    private fun stopEngine() {
        if (running) runCatching { Wgbridge.stop() }
        running = false
        closeDescriptor()
    }

    private fun closeDescriptor() {
        runCatching { descriptor?.close() }
        descriptor = null
    }

    override fun onRevoke() {
        lastError = "VPN 授权被系统收回"
        stopEngine()
        stopSelf()
    }

    override fun onDestroy() {
        stopEngine()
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
            .setSmallIcon(R.mipmap.ic_launcher)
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
        const val EXTRA_PORT = "port"

        private const val CHANNEL = "windgap-kernel"
        private const val NOTIFICATION_ID = 41

        /** Read by [com.looomix.windgap.core.KernelBackend]; same process. */
        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var lastError: String? = null
    }
}

package org.caojun.mihomokit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.util.concurrent.Executors
import org.caojun.mihomokit.core.Core
import org.caojun.mihomokit.core.SocketProtector

/**
 * 承载 mihomo 内核的 VpnService：
 * 1. 用 Builder 建立 TUN（只允许名单内应用进入 VPN），拿到 fd；
 * 2. 交给 mihomo（[Core.start]）接管名单内应用流量；
 * 3. 以前台服务 + 通知保持运行，用户断开/系统撤销时清理内核。
 *
 * 名单外应用由系统直接绕过 VPN，不经过内核；因此名单变化需要重建 VPN。
 */
class MihomoVpnService : VpnService() {

    @Volatile
    private var destroyed = false

    // 内核出站 socket 必须保护，否则会重新进入 TUN 形成回环
    private val protector: SocketProtector = SocketProtector { fd -> protect(fd.toInt()) }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onDestroy() {
        destroyed = true
        val failed = MihomoVpn.state.value is VpnState.Failed
        if (!failed) {
            MihomoVpn.publish(VpnState.Disconnected)
        }
        // 内核清理放到串行执行器，避免阻塞主线程，并与下一次启动保持先后顺序
        coreExecutor.execute { Core.reset() }
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == MihomoVpn.ACTION_STOP) {
            // 先关闭 TUN/内核，让系统 VPN 绑定解除，再停止服务；避免 stopSelf 被系统绑定拖住
            if (MihomoVpn.state.value !is VpnState.Failed) {
                MihomoVpn.publish(VpnState.Disconnected)
            }
            destroyed = true
            coreExecutor.execute {
                Core.reset()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (intent?.action != MihomoVpn.ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }
        val configYaml = intent.getStringExtra(MihomoVpn.EXTRA_CONFIG_YAML)
        val port = intent.getIntExtra(MihomoVpn.EXTRA_CONTROLLER_PORT, -1)
        val host = intent.getStringExtra(MihomoVpn.EXTRA_CONTROLLER_HOST) ?: "127.0.0.1"
        val secret = intent.getStringExtra(MihomoVpn.EXTRA_CONTROLLER_SECRET) ?: ""
        val options = VpnOptions(
            sessionName = intent.getStringExtra(MihomoVpn.EXTRA_SESSION_NAME) ?: VpnOptions().sessionName,
            mtu = intent.getIntExtra(MihomoVpn.EXTRA_MTU, VpnOptions.DEFAULT_MTU),
            enableIpv6 = intent.getBooleanExtra(MihomoVpn.EXTRA_ENABLE_IPV6, true),
            allowedPackages = intent.getStringArrayListExtra(MihomoVpn.EXTRA_ALLOWED_PACKAGES).orEmpty(),
            notificationTitle = intent.getStringExtra(MihomoVpn.EXTRA_NOTIFICATION_TITLE),
            notificationText = intent.getStringExtra(MihomoVpn.EXTRA_NOTIFICATION_TEXT),
        )

        if (configYaml.isNullOrBlank() || port !in 1..65535) {
            MihomoVpn.publish(VpnState.Failed(getString(R.string.mihomokit_error_missing_config)))
            stopSelf()
            return START_NOT_STICKY
        }


        val title = options.notificationTitle ?: getString(R.string.mihomokit_notification_title)
        startInForeground(buildNotification(title, getString(R.string.mihomokit_notification_connecting)))

        val controller = ControllerInfo(host = host, port = port, secret = secret)
        coreExecutor.execute { connect(configYaml, controller, options, title) }
        return START_NOT_STICKY
    }

    private fun connect(configYaml: String, controller: ControllerInfo, options: VpnOptions, title: String) {
        try {
            val tun = establishTun(options)
                ?: throw IllegalStateException(getString(R.string.mihomokit_error_establish_rejected))
            val fd = tun.detachFd()
            // 方案 B：不注册 protect 回调（否则 mihomo 会忽略 interface-name），
            // 由宿主在 YAML 中写入底层网络接口名，让内核出站直接绑定到底层网卡。
            val error = Core.start(
                MihomoVpn.homeDir(this).absolutePath,
                configYaml,
                fd.toLong(),
                options.enableIpv6,
                options.mtu.toLong(),
            )
            Thread.sleep(300)
            if (destroyed) {
                // 启动期间用户已断开
                Core.reset()
                return
            }
            if (error.isNotEmpty()) {
                runCatching { ParcelFileDescriptor.adoptFd(fd).close() }
                Core.reset()
                throw IllegalStateException(error)
            }
            MihomoVpn.publish(VpnState.Connected(controller))
            notify(buildNotification(title, getString(R.string.mihomokit_notification_connected)))
        } catch (t: Throwable) {
            Core.reset()
            if (!destroyed) {
                MihomoVpn.publish(VpnState.Failed(t.message ?: t.javaClass.simpleName))
                stopSelf()
            }
        }
    }

    private fun establishTun(options: VpnOptions): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession(options.sessionName)
            .addAddress(VpnOptions.TUN_GATEWAY4, VpnOptions.TUN_PREFIX4)
            .addDnsServer(VpnOptions.TUN_DNS4)
            .addRoute("0.0.0.0", 0)
            .setMtu(options.mtu)
        if (options.enableIpv6) {
            builder.addAddress(VpnOptions.TUN_GATEWAY6, VpnOptions.TUN_PREFIX6)
            builder.addDnsServer(VpnOptions.TUN_DNS6)
            builder.addRoute("::", 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }
        // 只允许名单内应用进入 VPN；自身包名始终加入，保证 allowed 列表非空且
        // 名单外应用（包括浏览器）完全绕过 VPN。内核出站通过 interface-name 绑定底层网卡。
        val allowed = (options.allowedPackages + packageName).distinct()
        for (pkg in allowed) {
            runCatching { builder.addAllowedApplication(pkg) }
        }
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            val pi = PendingIntent.getActivity(
                this,
                0,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setConfigureIntent(pi)
        }
        return builder.establish()
    }

    override fun onRevoke() {
        stopSelf()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.mihomokit_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.mihomokit_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, text: String): Notification {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        val contentIntent = launch?.let {
            PendingIntent.getActivity(
                this,
                1,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nudgelane)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .apply { if (contentIntent != null) setContentIntent(contentIntent) }
            .build()
    }

    private fun startInForeground(notification: Notification) {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            },
        )
    }

    private fun notify(notification: Notification) {
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
        }
    }

    private companion object {
        const val CHANNEL_ID = "mihomokit_vpn"
        const val NOTIFICATION_ID = 1001

        // 所有内核启动/停止操作共用同一个串行执行器，跨 Service 实例保持顺序
        val coreExecutor: java.util.concurrent.ExecutorService = Executors.newSingleThreadExecutor()
    }
}

package org.caojun.mihomokit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import org.caojun.mihomokit.core.Core
import org.caojun.mihomokit.core.PackageNameResolver
import org.caojun.mihomokit.core.SocketProtector
import org.caojun.mihomokit.core.SocketUidResolver

/**
 * 承载 mihomo 内核的 VpnService：
 * 1. 用 Builder 建立全量 TUN（仅排除宿主自身），拿到 fd；
 * 2. 交给 mihomo（[Core.start]），由内核对全部应用流量按进程名规则分流；
 * 3. 以前台服务 + 通知保持运行，用户断开/系统撤销时清理内核。
 *
 * 代理名单通过 [VpnOptions.proxyPackages] 传给内核做 PROCESS-NAME 匹配。
 */
class MihomoVpnService : VpnService() {

    @Volatile
    private var destroyed = false

    // 内核出站 socket 必须保护，否则会重新进入 TUN 形成回环
    private val protectAttempts = java.util.concurrent.atomic.AtomicInteger()
    private val protector: SocketProtector = SocketProtector { fd ->
        val result = runCatching { protect(fd.toInt()) }
        if (protectAttempts.getAndIncrement() < 30) {
            runCatching {
                File(MihomoVpn.homeDir(this), "protect_debug.log").appendText(
                    "fd=$fd ok=${result.getOrNull()} err=${result.exceptionOrNull()?.message}\n"
                )
            }
        }
        result.getOrDefault(false)
    }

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
            // 不在这里提前发布 Disconnected：等 onDestroy 真正销毁服务后再发布，
            // 避免宿主收到 Disconnected 后立即重新 start 时与旧服务的 stopSelf 竞态
            // （新启动被旧服务的 destroyed 标记/停止任务取消）。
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
            proxyPackages = intent.getStringArrayListExtra(MihomoVpn.EXTRA_PROXY_PACKAGES).orEmpty(),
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
            // 内核出站 socket 通过 VpnService.protect 绕过 VPN，避免回环
            Core.setProtect(protector)
            // 全量 VPN 下，内核需要通过 socket 五元组反查 UID、再查包名做 PROCESS-NAME 匹配
            val preferredPackages = options.proxyPackages.toSet()
            Core.setPackageResolver(object : PackageNameResolver {
                override fun resolvePackage(uid: Long): String {
                    val packages = packageManager.getPackagesForUid(uid.toInt()).orEmpty()
                    return packages.firstOrNull { it in preferredPackages } ?: packages.firstOrNull().orEmpty()
                }
            })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val connectivity = getSystemService(ConnectivityManager::class.java)
                Core.setSocketUidResolver(object : SocketUidResolver {
                    override fun resolveUid(
                        protocol: Long,
                        sourceIp: String,
                        sourcePort: Long,
                        targetIp: String,
                        targetPort: Long,
                    ): Long {
                        if (connectivity == null) return -1L
                        return runCatching {
                            val local = InetSocketAddress(InetAddress.getByName(sourceIp), sourcePort.toInt())
                            val remote = InetSocketAddress(InetAddress.getByName(targetIp), targetPort.toInt())
                            connectivity.getConnectionOwnerUid(protocol.toInt(), local, remote).toLong()
                        }.getOrDefault(-1L)
                    }
                })
            }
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
            .setBlocking(false)
        // 允许绕过：被排除的宿主自身需要直连网络，否则在非绕过（锁定）模式下会断网
        builder.allowBypass()
        if (options.enableIpv6) {
            builder.addAddress(VpnOptions.TUN_GATEWAY6, VpnOptions.TUN_PREFIX6)
            builder.addDnsServer(VpnOptions.TUN_DNS6)
            builder.addRoute("::", 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }
        // DIAGNOSTIC: keep self inside VPN; rely on protect() for kernel outbound
        // runCatching { builder.addDisallowedApplication(packageName) }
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

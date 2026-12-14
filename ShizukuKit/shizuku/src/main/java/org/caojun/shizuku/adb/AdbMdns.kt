package org.caojun.shizuku.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import org.caojun.shizuku.ShellBridgeDebugLog
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 通过 mDNS 找无线调试端口。
 *
 * 无线调试开启后会广播 `_adb-tls-connect._tcp`；点“使用配对码配对设备”时会额外
 * 广播 `_adb-tls-pairing._tcp`。端口每次开关都会变，所以每次都重新发现。
 *
 * Android 14+ 的 `resolveService` 在部分 ROM 上不回调，改用新的
 * `registerServiceInfoCallback` 获取地址；旧系统仍然走 `resolveService`。
 *
 * NsdManager 同一时间只允许一个发现任务，且 stop 是异步的；这里串行化
 * 所有发现请求，并在“启动发现失败”时重试。
 */
internal class AdbMdns(context: Context) {

    data class Endpoint(val host: String, val port: Int)

    private val manager: NsdManager? =
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    /** 阻塞等待一个端点，超时返回 null。调用方需要在 IO 线程执行。 */
    fun await(serviceType: String, timeoutMs: Long, verifyPort: Boolean = true): Endpoint? {
        val nsd = manager ?: return null
        val deadline = System.currentTimeMillis() + timeoutMs

        synchronized(DISCOVERY_LOCK) {
            var attempt = 0
            while (System.currentTimeMillis() < deadline && attempt < MAX_ATTEMPTS) {
                attempt++
                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1_000L)
                val session = Session(nsd)
                val started = runCatching {
                    nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, session)
                }.onFailure {
                    Log.w(TAG, "discoverServices $serviceType failed", it)
                }.isSuccess

                if (!started) {
                    sleep(400L)
                    continue
                }
                ShellBridgeDebugLog.log(
                    "discovery started: $serviceType attempt=$attempt session=${session.id}"
                )

                val endpoint = session.await(remaining, verifyPort)
                ShellBridgeDebugLog.log(
                    "await returned: [${session.id}] $serviceType endpoint=$endpoint"
                )
                runCatching { nsd.stopServiceDiscovery(session) }
                session.close()

                if (endpoint != null) return endpoint

                if (!session.startFailed) {
                    // 发现正常运行，只是没找到服务：按超时处理。
                    return null
                }
                Log.w(TAG, "discovery $serviceType not started, retry $attempt")
                // 给系统时间完成上一次 stopServiceDiscovery。
                sleep(500L)
            }
        }
        return null
    }

    private fun sleep(millis: Long) {
        runCatching { Thread.sleep(millis) }
    }

    private class Session(private val nsd: NsdManager) :
        NsdManager.DiscoveryListener, NsdManager.ResolveListener {

        private val lock = Any()
        private val pending = ArrayDeque<NsdServiceInfo>()
        private val callbacks = mutableSetOf<NsdManager.ServiceInfoCallback>()
        private val candidates = mutableListOf<Endpoint>()
        private var resolving = false

        val id: Int = System.identityHashCode(this)

        @Volatile
        var startFailed = false
            private set

        @Volatile
        private var closed = false

        /**
         * 阻塞轮询而不是 CountDownLatch：NsdManager 的回调线程行为在部分 ROM 上
         * 不可预期，轮询更稳，也不会因为漏掉一次 countDown 就永远卡住。
         *
         * mDNS 里可能同时存在同一个设备的旧端口和新端口（`name` / `name (2)`），
         * 所以对候选地址做一次 TCP 连通性检查，跳过已经失效的端口。
         */
        fun await(timeoutMs: Long, verifyPort: Boolean): Endpoint? {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val snapshot = synchronized(lock) { candidates.toList() }
                for (candidate in snapshot) {
                    if (!verifyPort || isPortOpen(candidate)) return candidate
                    synchronized(lock) { candidates.remove(candidate) }
                }
                if (startFailed && synchronized(lock) { candidates.isEmpty() }) return null
                runCatching { Thread.sleep(200L) }.onFailure { return null }
            }
            return null
        }

        private fun addCandidate(host: String?, port: Int) {
            if (host.isNullOrBlank() || port <= 0) return
            val endpoint = Endpoint(host, port)
            synchronized(lock) {
                if (candidates.none { it == endpoint }) candidates.add(endpoint)
            }
        }

        private fun isPortOpen(endpoint: Endpoint): Boolean = runCatching {
            java.net.Socket().use {
                it.connect(java.net.InetSocketAddress(endpoint.host, endpoint.port), PORT_CHECK_TIMEOUT_MS)
            }
            true
        }.getOrDefault(false)

        fun close() {
            closed = true
            val active = synchronized(lock) {
                val copy = callbacks.toList()
                callbacks.clear()
                copy
            }
            active.forEach { callback ->
                runCatching { nsd.unregisterServiceInfoCallback(callback) }
            }
        }

        override fun onDiscoveryStarted(serviceType: String) = Unit

        override fun onDiscoveryStopped(serviceType: String) = Unit

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "start discovery failed: $serviceType error=$errorCode")
            ShellBridgeDebugLog.log("discovery start failed: $serviceType error=$errorCode")
            startFailed = true
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            if (closed) return
            ShellBridgeDebugLog.log(
                "service found: [$id] ${serviceInfo.serviceName} ${serviceInfo.serviceType}"
            )
            val first = synchronized(lock) {
                pending.addLast(serviceInfo)
                if (resolving) return
                resolving = true
                pending.removeFirstOrNull()
            }
            if (first != null) resolve(first)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            Log.w(TAG, "resolve failed: ${serviceInfo.serviceName} error=$errorCode")
            ShellBridgeDebugLog.log("resolve failed: ${serviceInfo.serviceName} error=$errorCode")
            next()
        }

        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
            @Suppress("DEPRECATION")
            val address = serviceInfo.host
            val host = address?.hostAddress ?: localWlanAddress()
            ShellBridgeDebugLog.log(
                "resolved ${serviceInfo.serviceName} -> host=$host port=${serviceInfo.port}"
            )
            // 本机 mDNS 有时解析到 127.0.0.1，有时解析到 wlan 地址；
            // 两种都能连上 adbd，所以不排除回环地址。
            addCandidate(host, serviceInfo.port)
            next()
        }

        /** 部分 ROM 的 NSD 回调不带地址，此时用本机 WLAN 地址兜底。 */
        private fun localWlanAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces()
                .toList()
                .asSequence()
                .flatMap { it.inetAddresses.toList().asSequence() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
        }.getOrNull()

        private fun next() {
            if (closed) return
            val service = synchronized(lock) {
                pending.removeFirstOrNull().also { if (it == null) resolving = false }
            }
            if (service != null) resolve(service)
        }

        @Suppress("DEPRECATION")
        private fun resolve(serviceInfo: NsdServiceInfo) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                resolveWithCallback(serviceInfo)
            } else {
                runCatching { nsd.resolveService(serviceInfo, this) }.onFailure {
                    Log.w(TAG, "resolveService failed", it)
                    ShellBridgeDebugLog.log("resolveService failed: ${it.message}")
                    next()
                }
            }
        }

        private fun resolveWithCallback(serviceInfo: NsdServiceInfo) {
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceUpdated(info: NsdServiceInfo) {
                    val addresses = info.hostAddresses
                    val resolvedHost = addresses.firstOrNull { !it.isLoopbackAddress }?.hostAddress
                        ?: addresses.firstOrNull()?.hostAddress
                    val host = resolvedHost ?: localWlanAddress()
                    ShellBridgeDebugLog.log(
                        "service updated ${info.serviceName} " +
                            "addrs=${addresses.map { it.hostAddress }} port=${info.port} host=$host"
                    )
                    if (!host.isNullOrBlank() && info.port > 0) {
                        addCandidate(host, info.port)
                    }
                    // 继续解析下一个服务；这里只做入队，不 unregister（避免与系统服务互相等待）。
                    next()
                }

                override fun onServiceLost() {
                    ShellBridgeDebugLog.log("service lost ${serviceInfo.serviceName}")
                    next()
                }

                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    Log.w(TAG, "registerServiceInfoCallback failed: $errorCode")
                    ShellBridgeDebugLog.log("registerServiceInfoCallback failed: $errorCode")
                    next()
                }

                override fun onServiceInfoCallbackUnregistered() = Unit
            }

            synchronized(lock) { callbacks.add(callback) }
            runCatching {
                nsd.registerServiceInfoCallback(serviceInfo, CALLBACK_EXECUTOR, callback)
            }.onFailure {
                ShellBridgeDebugLog.log("registerServiceInfoCallback threw: ${it.message}")
                finish(callback)
            }
        }

        private fun finish(callback: NsdManager.ServiceInfoCallback) {
            val removed = synchronized(lock) { callbacks.remove(callback) }
            if (removed) {
                runCatching { nsd.unregisterServiceInfoCallback(callback) }
            }
            next()
        }
    }

    private companion object {
        const val TAG = "ShellBridge"
        const val MAX_ATTEMPTS = 4
        const val PORT_CHECK_TIMEOUT_MS = 800

        /** NsdManager 是进程级单例，多个 AdbMdns 实例也要排队。 */
        val DISCOVERY_LOCK = Any()

        /**
         * NsdManager 的回调线程，进程内常驻。
         * 不能 shutdown：系统还会往它投递 onServiceInfoCallbackUnregistered，
         * 线程池关闭会抛 RejectedExecutionException 导致进程崩溃。
         */
        val CALLBACK_EXECUTOR: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "shellbridge-nsd").apply { isDaemon = true }
        }
    }
}

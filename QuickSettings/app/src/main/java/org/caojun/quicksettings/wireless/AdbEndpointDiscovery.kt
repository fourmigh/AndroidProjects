package org.caojun.quicksettings.wireless

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/** 无线调试 mDNS 广播出来的一个连接端点。 */
data class AdbEndpoint(
    val host: String,
    val port: Int,
    /** true = 配对端口（`adb pair`），false = 连接端口（`adb connect`）。 */
    val pairing: Boolean,
)

/**
 * 通过 mDNS 发现无线调试的随机端口。
 *
 * 无线调试开启后，系统会广播 `_adb-tls-connect._tcp`（已配对连接）
 * 和 `_adb-tls-pairing._tcp`（首次配对）。端口每次开启都会变，所以不做缓存。
 */
class AdbEndpointDiscovery(context: Context) {

    private val appContext = context.applicationContext
    private val nsd: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val queue = ArrayDeque<Pending>()
    /** key = 类型 + 主机，同一主机只保留最新端口。 */
    private val found = LinkedHashMap<String, AdbEndpoint>()
    /** mDNS 服务名 -> found 的 key，用于 onServiceLost 精确移除。 */
    private val serviceKeys = HashMap<String, String>()
    private var resolving = false
    private var started = false
    /** 每次 start/stop 递增，丢弃过期的探测结果。 */
    @Volatile
    private var generation = 0
    @Volatile
    private var callback: ((List<AdbEndpoint>) -> Unit)? = null

    private data class Pending(val info: NsdServiceInfo, val pairing: Boolean)

    /** 开始发现；重复调用不会重复注册，只补发当前结果。 */
    fun start(onResult: (List<AdbEndpoint>) -> Unit) {
        callback = onResult
        if (started) {
            onResult(snapshot())
            return
        }
        val manager = nsd ?: return
        started = true
        generation++
        discover(manager, TYPE_CONNECT, pairing = false)
        discover(manager, TYPE_PAIRING, pairing = true)
    }

    fun stop() {
        started = false
        generation++
        callback = null
        listeners.forEach { listener ->
            runCatching { nsd?.stopServiceDiscovery(listener) }
        }
        listeners.clear()
        queue.clear()
        found.clear()
        serviceKeys.clear()
        resolving = false
    }

    private fun discover(manager: NsdManager, type: String, pairing: Boolean) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                synchronized(queue) {
                    queue.addLast(Pending(serviceInfo, pairing))
                }
                pump(manager)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val key = synchronized(serviceKeys) {
                    serviceKeys.remove(serviceKey(pairing, serviceInfo.serviceName))
                } ?: return
                val removed = synchronized(found) { found.remove(key) }
                if (removed != null) {
                    Log.d(TAG, "service lost: ${serviceInfo.serviceName}")
                    callback?.invoke(snapshot())
                }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "start discovery failed: $serviceType error=$errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "stop discovery failed: $serviceType error=$errorCode")
            }
        }
        listeners += listener
        runCatching {
            manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            Log.w(TAG, "discoverServices failed: $type", it)
        }
    }

    /** NsdManager 同一时间只允许一个 resolve，这里串行处理。 */
    private fun pump(manager: NsdManager) {
        if (resolving) return
        val pending = synchronized(queue) { queue.removeFirstOrNull() } ?: return
        resolving = true
        @Suppress("DEPRECATION")
        manager.resolveService(
            pending.info,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "resolve failed: ${serviceInfo.serviceName} error=$errorCode")
                    resolving = false
                    pump(manager)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val address = serviceInfo.host
                    val host = address?.hostAddress
                    val loopback = address?.isLoopbackAddress == true
                    if (!host.isNullOrBlank() && !loopback) {
                        publish(pending, host, serviceInfo.port)
                    }
                    resolving = false
                    pump(manager)
                }
            }
        )
    }

    /**
     * 旧的 mDNS 记录可能仍指向已经关闭的端口，直接发布会让 UI 显示错的
     * `adb connect`。连接端口先做一次 TCP 探测；配对端口只在系统配对弹窗
     * 打开时才监听，不做探测。
     */
    private fun publish(pending: Pending, host: String, port: Int) {
        if (pending.pairing) {
            publishResolved(pending, host, port)
            return
        }
        val current = generation
        thread(isDaemon = true, name = "adb-endpoint-probe") {
            if (!isReachable(host, port)) {
                Log.d(TAG, "skip unreachable endpoint: $host:$port")
                return@thread
            }
            if (current != generation) return@thread
            publishResolved(pending, host, port)
        }
    }

    private fun publishResolved(pending: Pending, host: String, port: Int) {
        if (callback == null) return
        val endpoint = AdbEndpoint(host, port, pending.pairing)
        // 端口每次开关都会变；同一主机覆盖旧值，避免残留过期端口。
        val key = endpointKey(pending.pairing, host)
        synchronized(found) { found[key] = endpoint }
        synchronized(serviceKeys) {
            serviceKeys[serviceKey(pending.pairing, pending.info.serviceName)] = key
        }
        callback?.invoke(snapshot())
    }

    private fun isReachable(host: String, port: Int): Boolean = runCatching {
        Socket().use { socket -> socket.connect(InetSocketAddress(host, port), PROBE_TIMEOUT_MS) }
        true
    }.getOrDefault(false)

    private fun snapshot(): List<AdbEndpoint> = synchronized(found) { found.values.toList() }

    companion object {
        private const val TAG = "AdbEndpointDiscovery"
        private const val TYPE_CONNECT = "_adb-tls-connect._tcp"
        private const val TYPE_PAIRING = "_adb-tls-pairing._tcp"
        private const val PROBE_TIMEOUT_MS = 300

        private fun endpointKey(pairing: Boolean, host: String) = "$pairing-$host"

        private fun serviceKey(pairing: Boolean, serviceName: String) =
            "$pairing-$serviceName"

        /** 当前网络的 IPv4 地址，用于拼 `adb connect ip:port`。 */
        fun localIpAddress(context: Context): String? {
            val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
            val network = manager.activeNetwork ?: return null
            val properties = manager.getLinkProperties(network) ?: return null
            val addresses = properties.linkAddresses.map { it.address }
            val ipv4 = addresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            return (ipv4 ?: addresses.firstOrNull { !it.isLoopbackAddress })?.hostAddress
        }
    }
}
